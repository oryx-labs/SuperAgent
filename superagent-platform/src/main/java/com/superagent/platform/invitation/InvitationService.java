package com.superagent.platform.invitation;

import com.superagent.api.invitation.AcceptanceDto;
import com.superagent.api.invitation.InvitationDto;
import com.superagent.api.invitation.InvitationRequests;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.invitation.Invitation;
import com.superagent.core.invitation.InvitationStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Inviting people without handing them a password: the administrator issues a one-time link (only its hash is stored),
 * the person opens it, sees who it is for, chooses a password, and only then is the account made. Nothing exists if
 * the link is never used, and nobody can join by guessing a name.
 */
@Service
public class InvitationService {

    public static final Duration TTL = Duration.ofDays(7);
    static final int MIN_PASSWORD = com.superagent.platform.user.PasswordPolicy.MIN_LENGTH;

    private final InvitationStore invitations;
    private final UserStore users;
    private final PasswordEncoder encoder;
    private AuditRecorder audit; // null in tests: nothing to record
    private com.superagent.core.sandbox.SandboxOwners sandboxes; // null in tests: no persistent sandboxes

    public InvitationService(InvitationStore invitations, UserStore users, PasswordEncoder encoder) {
        this.invitations = invitations;
        this.users = users;
        this.encoder = encoder;
    }

    @Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    @Autowired(required = false)
    void setSandboxes(com.superagent.core.sandbox.SandboxOwners sandboxes) {
        this.sandboxes = sandboxes;
    }

    public record Issued(String token, InvitationDto invitation) {
    }

    public Issued issue(String actor, InvitationRequests.Create request) {
        String username = request == null || request.username() == null ? "" : request.username().strip();
        if (username.isEmpty()) {
            throw new IllegalArgumentException("用户名必填");
        }
        if (users.findByUsername(username).isPresent()) {
            throw new IllegalArgumentException("这个用户名已经被使用");
        }
        String phone = blankToNull(request.phone());
        if (phone != null && users.phoneInUse(phone, null)) {
            throw new IllegalArgumentException("这个手机号已经属于其他账号");
        }
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        String token = "sinv_" + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        Instant now = Instant.now();
        Invitation invitation = new Invitation(UUID.randomUUID().toString(), hash(token), username,
                blankToNull(request.displayName()), phone, List.of("USER"), actor, now, now.plus(TTL), null, null);
        invitations.save(invitation);
        record(actor, "invitation.create", invitation);
        return new Issued(token, dto(invitation));
    }

    /** Invitations still waiting to be accepted. */
    public List<InvitationDto> open() {
        return invitations.listOpen(Instant.now()).stream().map(InvitationService::dto).toList();
    }

    public void revoke(String id, String actor) {
        Invitation invitation = invitations.find(id)
                .orElseThrow(() -> new NotFoundException("邀请不存在: " + id));
        invitations.delete(id);
        record(actor, "invitation.revoke", invitation);
    }

    /** Who the link is for; the accept page shows this before asking for the password. */
    public AcceptanceDto peek(String token) {
        InvitationStore.CompanyInvitation found = active(token);
        return new AcceptanceDto(found.companyId(), found.invitation().username(),
                found.invitation().displayName());
    }

    /** Makes the account: the invitation names it, the person chooses the password. */
    public void accept(String token, String password) {
        InvitationStore.CompanyInvitation found = active(token);
        com.superagent.platform.user.PasswordPolicy.require(password, "密码");
        TenantContext.run(found.companyId(), () -> {
            Invitation invitation = invitations.find(found.invitation().id())
                    .orElseThrow(() -> new IllegalArgumentException("邀请已失效"));
            if (!invitation.open(Instant.now())) {
                throw new IllegalArgumentException("邀请已失效，请联系管理员重新邀请");
            }
            if (users.findByUsername(invitation.username()).isPresent()) {
                throw new IllegalArgumentException("账号已存在，请直接登录");
            }
            Instant now = Instant.now();
            User user = users.save(new User(UUID.randomUUID().toString(), invitation.username(),
                    invitation.displayName(), Set.of("USER"), true, encoder.encode(password), invitation.phone(),
                    null, UserSource.LOCAL, now, now));
            invitations.save(invitation.accepted(user.id(), now));
            if (sandboxes != null) {
                sandboxes.assignPersonal(user.id());
            }
            record(user.id(), "invitation.accept", invitation);
        });
    }

    private InvitationStore.CompanyInvitation active(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("邀请无效");
        }
        InvitationStore.CompanyInvitation found = invitations.findByHashGlobal(hash(token.strip()))
                .orElseThrow(() -> new IllegalArgumentException("邀请无效或已使用"));
        if (!found.invitation().open(Instant.now())) {
            throw new IllegalArgumentException("邀请已失效，请联系管理员重新邀请");
        }
        return found;
    }

    private void record(String actor, String action, Invitation invitation) {
        if (audit != null && actor != null) {
            audit.record(actor, action, "invitation", invitation.id(), invitation.username(), "username="
                    + invitation.username() + (invitation.phone() == null ? "" : "; phone=" + invitation.phone()));
        }
    }

    private static InvitationDto dto(Invitation i) {
        return new InvitationDto(i.id(), i.username(), i.displayName(), i.phone(), i.createdAt(), i.expiresAt());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
