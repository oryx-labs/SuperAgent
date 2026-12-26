package com.superagent.platform.tenant;

import com.superagent.core.error.ConflictException;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Organizations: anyone can register one with its name and an English name, and gets its admin account with a
 * generated password, shown once. The English name is the organization's identifier: what everyone types at sign-in
 * to say which organization they belong to, and the admin's username. All organizations are equal, except the platform
 * operator's ({@link Company#DEFAULT_ID}: it manages the platform's Workers), which nobody can register: its admin is
 * made by {@link #ensureOperator} on the first start.
 */
@Service
public class OrganizationService {

    private static final Logger log = LoggerFactory.getLogger(OrganizationService.class);

    /** The English name: lowercase letters, digits and inner hyphens; starts with a letter. */
    static final Pattern SHORT_NAME = Pattern.compile("[a-z][a-z0-9-]{1,30}[a-z0-9]");
    private static final Set<String> RESERVED = Set.of("admin", "api", "www", "root", "system", "login", "mcp",
            "static", "support", "help", "default", "platform", Company.DEFAULT_ID);
    private static final String PASSWORD_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

    private final CompanyService companies;
    private final UserStore users;
    private final PasswordEncoder encoder;
    private final SecureRandom random = new SecureRandom();
    private com.superagent.core.sandbox.SandboxOwners sandboxes; // null in tests: no persistent sandboxes

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSandboxes(com.superagent.core.sandbox.SandboxOwners sandboxes) {
        this.sandboxes = sandboxes;
    }

    /** What a new organization's admin needs to sign in; the password is shown once and never kept in clear. */
    public record Registered(String org, String name, String username, String password) {
    }

    /** Whether anyone may register an organization from the sign-in page (superagent.registration.enabled). */
    private final boolean registrationOpen;

    public OrganizationService(CompanyService companies, UserStore users, PasswordEncoder encoder) {
        this(companies, users, encoder, true);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OrganizationService(CompanyService companies, UserStore users, PasswordEncoder encoder,
                               @org.springframework.beans.factory.annotation.Value("${superagent.registration.enabled:true}")
                               boolean registrationOpen) {
        this.registrationOpen = registrationOpen;
        this.companies = companies;
        this.users = users;
        this.encoder = encoder;
    }

    public boolean registrationOpen() {
        return registrationOpen;
    }

    /** Registers an organization and its admin; the admin's username is its English name. */
    public Registered register(String name, String englishName) {
        if (!registrationOpen) {
            throw new RegistrationClosedException();
        }
        String clean = cleanName(name);
        String org = englishName == null ? "" : englishName.strip().toLowerCase(Locale.ROOT);
        if (org.isEmpty()) {
            throw new IllegalArgumentException("请填写组织的英文名");
        }
        if (!valid(org)) {
            throw new IllegalArgumentException("英文名只能用小写字母、数字和连字符，以字母开头，3 到 32 位，例如 acme 或 acme-china");
        }
        if (RESERVED.contains(org)) {
            throw new IllegalArgumentException("英文名「" + org + "」是保留词，请换一个");
        }
        String password = newPassword();
        User admin = admin(org, clean, password);
        synchronized (this) {
            if (companies.exists(org)) {
                throw new ShortNameTakenException(org);
            }
            companies.create(org, clean);
            TenantContext.run(org, () -> {
                users.save(admin);
                if (sandboxes != null) {
                    sandboxes.assignPersonal(admin.id());
                }
            });
        }
        log.info("organization {} ({}) registered", org, clean);
        return new Registered(org, clean, org, password);
    }

    /**
     * The platform operator's organization and its admin, made when it has nobody yet; the admin's password, or empty
     * when it already had someone.
     */
    public synchronized java.util.Optional<String> ensureOperator() {
        String org = Company.DEFAULT_ID;
        if (!companies.exists(org)) {
            String password = newPassword();
            User admin = admin(org, OPERATOR_NAME, password);
            companies.create(org, OPERATOR_NAME);
            TenantContext.run(org, () -> {
                users.save(admin);
                if (sandboxes != null) {
                    sandboxes.assignPersonal(admin.id());
                }
            });
            log.info("platform operator's organization created: {}", org);
            return java.util.Optional.of(password);
        }
        if (!TenantContext.call(org, users::listUsers).isEmpty()) {
            return java.util.Optional.empty();
        }
        String password = newPassword();
        User admin = admin(org, OPERATOR_NAME, password);
        TenantContext.run(org, () -> {
            users.save(admin);
            if (sandboxes != null) {
                sandboxes.assignPersonal(admin.id());
            }
        });
        log.info("platform operator's admin created: organization {}, username {}", org, org);
        return java.util.Optional.of(password);
    }

    /**
     * The configured initial administrator (superagent.init.admin-username / admin-password): its organization and
     * username are both {@code username}. Makes the company and account when missing, or just the account in an
     * existing company; an existing account's password is never reset. Invalid or reserved names are skipped with one
     * warning.
     *
     * @return whether an account was created
     */
    public synchronized boolean ensureInitAdmin(String username, String password) {
        String org = username == null ? "" : username.strip();
        if (!valid(org) || RESERVED.contains(org)) {
            log.warn("superagent.init.admin-username is not a valid organization name or is reserved; no initial admin created");
            return false;
        }
        if (password == null || password.isBlank()) {
            log.warn("superagent.init.admin-password is empty; no initial admin created for organization {}", org);
            return false;
        }
        if (!companies.exists(org)) {
            User admin = admin(org, org, password);
            companies.create(org, org);
            TenantContext.run(org, () -> {
                users.save(admin);
                if (sandboxes != null) {
                    sandboxes.assignPersonal(admin.id());
                }
            });
            log.info("initial admin created: organization {}, username {}", org, org);
            return true;
        }
        if (TenantContext.call(org, () -> users.findByUsername(org)).isPresent()) {
            log.info("initial admin already exists: organization {}, username {} (password left unchanged)", org, org);
            return false;
        }
        User admin = admin(org, org, password);
        TenantContext.run(org, () -> {
            users.save(admin);
            if (sandboxes != null) {
                sandboxes.assignPersonal(admin.id());
            }
        });
        log.info("initial admin created in existing organization {}: username {}", org, org);
        return true;
    }

    static final String OPERATOR_NAME = "平台运营方";

    private User admin(String org, String orgName, String password) {
        Instant now = Instant.now();
        return new User(UUID.randomUUID().toString(), org, orgName + " 管理员", Set.of("ADMIN"), true,
                encoder.encode(password), null, null, UserSource.LOCAL, now, now, true);
    }

    private String newPassword() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 14; i++) {
            sb.append(PASSWORD_CHARS.charAt(random.nextInt(PASSWORD_CHARS.length())));
        }
        return sb.toString();
    }

    private static String cleanName(String name) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty() || n.length() > 64) {
            throw new IllegalArgumentException("请填写组织名称（最多 64 个字）");
        }
        return n;
    }

    static boolean valid(String s) {
        return s != null && SHORT_NAME.matcher(s).matches();
    }

    /** Registration is turned off on this server (superagent.registration.enabled=false). */
    public static class RegistrationClosedException extends com.superagent.core.error.ForbiddenException {
        RegistrationClosedException() {
            super("这台服务器没有开放注册组织，请联系管理员开通");
        }
    }

    /** That English name is already some organization's. */
    public static class ShortNameTakenException extends ConflictException {
        ShortNameTakenException(String org) {
            super("英文名「" + org + "」已被其他组织使用，请换一个");
        }
    }
}
