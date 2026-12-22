package com.superagent.platform.user;

import com.superagent.api.user.SaveUserRequest;
import com.superagent.api.user.UserDto;
import com.superagent.core.error.ConflictException;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.PhoneNumbers;
import com.superagent.core.user.User;
import com.superagent.core.user.UserIdentityStore;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import com.superagent.platform.tenant.QuotaService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Admin-facing user provisioning: this is the "入职/授权" list the preprovision-only
 * auth checks against. Passwords are BCrypt-hashed and never returned.
 */
@Service
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    private final UserStore users;
    private final PasswordEncoder encoder;
    private final QuotaService quotas;
    private final UserIdentityStore identities;

    private com.superagent.core.sandbox.SandboxOwners sandboxes; // null in tests: no persistent sandboxes
    private com.superagent.core.tenant.CompanyStore companies; // null in tests: no ownership rules to enforce
    private com.superagent.core.audit.AuditRecorder audit; // null in tests: nothing to record

    public UserService(UserStore users, PasswordEncoder encoder, QuotaService quotas, UserIdentityStore identities) {
        this.quotas = quotas;
        this.users = users;
        this.encoder = encoder;
        this.identities = identities;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAudit(com.superagent.core.audit.AuditRecorder audit) {
        this.audit = audit;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCompanies(com.superagent.core.tenant.CompanyStore companies) {
        this.companies = companies;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSandboxes(com.superagent.core.sandbox.SandboxOwners sandboxes) {
        this.sandboxes = sandboxes;
    }

    /** Everyone in the company who can sign in. */
    public List<UserDto> list() {
        var methods = users.lastLoginMethods();
        return users.listUsers().stream().map(u -> toDto(u, methods.get(u.id()))).toList();
    }

    public UserDto create(SaveUserRequest request) {
        return create(request, null);
    }

    /** {@code actor}: who is doing it (a user id); only the owner may create an administrator. */
    public UserDto create(SaveUserRequest request, String actor) {
        String username = clean(request.username());
        if (username.isEmpty()) {
            throw new IllegalArgumentException("username is required");
        }
        // Unique within the company (sign-in names the organization too).
        if (users.findByUsername(username).isPresent()) {
            throw new UsernameTakenException(username);
        }
        quotas.checkCanAddUser(users.listUsers().size());
        UserSource source = parseSource(request.source());
        String phone = storedPhone(request.phone(), null);
        if (source == UserSource.PHONE && phone == null) {
            throw new IllegalArgumentException("phone is required");
        }
        Set<String> granted = roles(request.roles());
        requireGuestNotAdmin(granted);
        requireCanManage(actor, null, granted);
        Instant now = Instant.now();
        User user = new User(
                UUID.randomUUID().toString(),
                username,
                blankToNull(request.displayName()),
                granted,
                request.enabled() == null || request.enabled(),
                hashIfPresent(request.password(), source),
                phone,
                blankToNull(request.externalId()),
                source, now, now, request.password() != null && !request.password().isBlank(),
                null, null, blankToNull(request.email()));
        users.save(user); // a password the admin set: the user replaces it at first sign-in
        if (sandboxes != null) {
            sandboxes.assignPersonal(user.id()); // their persistent sandbox is assigned at onboarding
        }
        audit(actor, "user.create", user, "roles=" + user.roles());
        log.info("provisioned user {} ({}, {})", username, source, user.roles());
        return toDto(user);
    }

    public UserDto update(String id, SaveUserRequest request) {
        return update(id, request, null);
    }

    /** {@code actor}: who is doing it; only the owner may grant or take away the administrator role. */
    public UserDto update(String id, SaveUserRequest request, String actor) {
        User existing = users.findById(id).orElseThrow(() -> new UserNotFoundException(id));
        String username = clean(request.username());
        if (username.isEmpty()) {
            username = existing.username();
        } else if (!username.equals(existing.username())
                && users.findByUsername(username).isPresent()) {
            throw new UsernameTakenException(username);
        }
        UserSource source = request.source() == null || request.source().isBlank()
                ? existing.source() : parseSource(request.source());
        String phone = request.phone() == null ? existing.phone() : storedPhone(request.phone(), id);
        boolean resetPassword = request.password() != null && !request.password().isBlank();
        if (resetPassword) {
            PasswordPolicy.require(request.password(), "密码");
        }
        String passwordHash = resetPassword ? encoder.encode(request.password()) : existing.passwordHash();
        boolean enabled = request.enabled() == null ? existing.enabled() : request.enabled();
        Set<String> nextRoles = request.roles() != null ? roles(request.roles()) : existing.roles();
        requireGuestNotAdmin(nextRoles);
        requireCanManage(actor, existing, nextRoles);
        // Leaving marks when; coming back clears it.
        java.time.Instant leftAt = enabled ? null : (existing.enabled() ? Instant.now() : existing.leftAt());
        User updated = new User(
                existing.id(), username,
                request.displayName() != null ? blankToNull(request.displayName()) : existing.displayName(),
                request.roles() != null ? roles(request.roles()) : existing.roles(),
                enabled,
                passwordHash,
                phone,
                request.externalId() != null ? blankToNull(request.externalId()) : existing.externalId(),
                source, existing.createdAt(), Instant.now(), resetPassword || existing.mustChangePassword(),
                existing.managerUserId(), leftAt,
                request.email() != null ? blankToNull(request.email()) : existing.email());
        requireOwnerStaysOwner(existing, updated);
        requireAnAdminLeft(existing, updated);
        users.save(updated);
        auditUpdate(actor, existing, updated, resetPassword);
        if (existing.enabled() && !updated.enabled()) {
            left(existing.id()); // what was kept for them goes; enabled again, they start afresh
        }
        if (events != null && !java.util.Objects.equals(existing.roles(), updated.roles())) {
            // A demoted admin keeps no admin session; a promoted one signs in again to get it.
            events.publishEvent(new com.superagent.core.user.RolesChanged(TenantContext.require(), existing.id()));
        }
        if (events != null && (existing.enabled() != updated.enabled()
                || !java.util.Objects.equals(existing.phone(), updated.phone())
                || !java.util.Objects.equals(existing.email(), updated.email())
                || !java.util.Objects.equals(existing.username(), updated.username())
                || !java.util.Objects.equals(existing.externalId(), updated.externalId()))) {
            // What permission decisions know about them changed: decide afresh.
            events.publishEvent(new com.superagent.core.permission.SubjectChanged(TenantContext.require(),
                    existing.id(), "profile"));
        }
        return toDto(updated);
    }

    /** A password chosen after proving the phone number: there is nothing left to change at the first sign-in. */
    public void resetPassword(String userId, String next) {
        User user = users.findById(userId).orElseThrow(() -> new UserNotFoundException(userId));
        PasswordPolicy.require(next, "新密码");
        users.save(user.withPasswordHash(encoder.encode(next)));
        audit(userId, "user.password.reset", user, "via=sms");
        if (events != null) {
            events.publishEvent(new com.superagent.core.user.PasswordChanged(TenantContext.require(), userId));
        }
    }

    /** Blank means no number; otherwise the one stored form, which must not belong to anyone else on the platform. */
    private String storedPhone(String raw, String userId) {
        if (blankToNull(raw) == null) {
            return null;
        }
        String phone = PhoneNumbers.normalize(raw);
        if (users.phoneInUse(phone, userId)) {
            throw new PhoneTakenException(phone);
        }
        return phone;
    }

    public void delete(String id) {
        delete(id, null);
    }

    /** {@code actor}: who is doing it; only the owner may delete an administrator. */
    public void delete(String id, String actor) {
        User existing = users.findById(id).orElseThrow(() -> new UserNotFoundException(id));
        if (isOwner(existing.id())) {
            throw new ConflictException("公司所有者不能删除，请先转让所有权");
        }
        requireCanDelete(actor, existing);
        requireAnAdminLeft(existing, null);
        identities.deleteByUser(id);
        users.delete(id); // its id is never given to anyone else, so nothing it owned passes to a newcomer
        if (sandboxes != null) {
            sandboxes.removePersonal(id); // their persistent sandbox goes with them
        }
        audit(actor, "user.delete", existing, "roles=" + existing.roles());
        if (existing.enabled()) {
            left(id); // a disabled one was told when disabled
        }
    }

    private void audit(String actor, String action, User target, String detail) {
        if (audit == null || actor == null || target == null) {
            return;
        }
        audit.record(actor, action, "user", target.id(), label(target), detail);
    }

    /** One event per change: roles, a reset password, being disabled or enabled, or anything else. */
    private void auditUpdate(String actor, User before, User after, boolean passwordReset) {
        if (audit == null || actor == null) {
            return;
        }
        boolean rolesChanged = !java.util.Objects.equals(before.roles(), after.roles());
        boolean statusChanged = before.enabled() != after.enabled();
        String action;
        String detail;
        if (rolesChanged) {
            action = "user.roles";
            detail = "roles " + before.roles() + " → " + after.roles();
        } else if (passwordReset) {
            action = "user.password.reset";
            detail = "password reset";
        } else if (statusChanged) {
            action = after.enabled() ? "user.enable" : "user.disable";
            detail = after.enabled() ? "enabled" : "disabled";
        } else {
            action = "user.update";
            detail = "profile updated";
        }
        audit.record(actor, action, "user", after.id(), label(after), detail);
    }

    private static String label(User u) {
        return u.displayName() == null || u.displayName().isBlank() ? u.username() : u.displayName();
    }

    /**
     * Only the company's owner grants or takes away the administrator role, and only the owner may edit or remove
     * another administrator. An administrator may still edit members (and their own profile); a company without a
     * recorded owner (one made before owners existed) keeps the old behaviour.
     */
    private void requireCanManage(String actor, User target, Set<String> nextRoles) {
        if (companies == null || actor == null || isOwner(actor)) {
            return;
        }
        String owner = TenantContext.current().flatMap(companies::find)
                .map(c -> c.ownerUserId()).orElse(null);
        if (owner != null && target != null && owner.equals(target.id())) {
            throw new ConflictException("只有公司所有者可以修改公司所有者");
        }
        if (target != null && target.isAdmin() && !target.id().equals(actor)) {
            throw new ConflictException("只有公司所有者可以修改其他管理员");
        }
        boolean grantingAdmin = nextRoles != null && nextRoles.contains("ADMIN")
                && (target == null || !target.isAdmin());
        boolean revokingAdmin = target != null && target.isAdmin()
                && (nextRoles == null || !nextRoles.contains("ADMIN"));
        if (grantingAdmin || revokingAdmin) {
            throw new ConflictException("只有公司所有者可以授予或撤销管理员");
        }
    }

    private void requireCanDelete(String actor, User target) {
        if (companies == null || actor == null || isOwner(actor)) {
            return;
        }
        if (target.isAdmin()) {
            throw new ConflictException("只有公司所有者可以删除管理员");
        }
    }

    private void left(String id) {
        if (events != null) {
            events.publishEvent(new com.superagent.core.tenant.EmployeeLeft(TenantContext.require(), id));
        }
    }

    private org.springframework.context.ApplicationEventPublisher events; // null in tests: nobody told

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEvents(org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
    }

    /** A company always keeps an enabled admin: otherwise no one could manage it again. The owner counts as one. */
    private void requireAnAdminLeft(User before, User after) {
        boolean wasAdmin = before.enabled() && isAdmin(before);
        boolean stillAdmin = after != null && after.enabled() && isAdmin(after);
        if (wasAdmin && !stillAdmin && users.listUsers().stream()
                .noneMatch(u -> !u.id().equals(before.id()) && u.enabled() && isAdmin(u))) {
            throw new IllegalArgumentException("这是公司唯一的管理员，不能删除、停用或取消管理员角色");
        }
    }

    /** Administrators by role, and the company's owner whatever their stored roles say. */
    private boolean isAdmin(User user) {
        return user.isAdmin() || isOwner(user.id());
    }

    /** The owner is a company attribute, not a role: it cannot be disabled or demoted here, only transferred. */
    private void requireOwnerStaysOwner(User before, User after) {
        if (!isOwner(before.id())) {
            return;
        }
        if (!after.enabled()) {
            throw new ConflictException("公司所有者不能停用，请先转让所有权");
        }
        if (after.roles() == null || !after.roles().contains("ADMIN")) {
            throw new ConflictException("公司所有者不能取消管理员角色，请先转让所有权");
        }
    }

    private boolean isOwner(String userId) {
        if (companies == null) {
            return false; // tests without ownership: no rule to enforce
        }
        return TenantContext.current().flatMap(companies::find)
                .map(c -> userId.equals(c.ownerUserId())).orElse(false);
    }

    private String hashIfPresent(String password, UserSource source) {
        if (password == null || password.isBlank()) {
            return null;
        }
        PasswordPolicy.require(password, "密码");
        return encoder.encode(password);
    }

    /** An external collaborator is not an employee: the two roles cannot be held together. */
    private static void requireGuestNotAdmin(Set<String> roles) {
        if (roles.contains("GUEST") && roles.contains("ADMIN")) {
            throw new IllegalArgumentException("外部协作者不能是管理员");
        }
    }

    private static Set<String> roles(List<String> roles) {
        if (roles == null || roles.isEmpty()) {
            return Set.of("USER");
        }
        Set<String> out = new LinkedHashSet<>();
        roles.forEach(r -> { if (r != null && !r.isBlank()) out.add(r.trim().toUpperCase()); });
        if (out.isEmpty()) {
            out.add("USER");
        }
        return out;
    }

    private static UserSource parseSource(String value) {
        return value == null || value.isBlank() ? UserSource.LOCAL : UserSource.valueOf(value.trim().toUpperCase());
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static UserDto toDto(User u) {
        return toDto(u, null);
    }

    private static UserDto toDto(User u, String lastLoginMethod) {
        return new UserDto(u.id(), u.username(), u.displayName(), List.copyOf(u.roles()), u.enabled(),
                u.phone(), u.email(), u.externalId(), u.source().name().toLowerCase(), u.createdAt(), lastLoginMethod);
    }
}
