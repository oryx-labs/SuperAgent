package com.superagent.platform.tenant;

import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStarted;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Anyone registers an organization and gets its admin; all organizations are equal. */
class OrganizationServiceTest {

    private final Map<String, Company> companies = new LinkedHashMap<>();
    /** Users per company: each store call reads the current one, as the real store does. */
    private final Map<String, Map<String, User>> users = new LinkedHashMap<>();
    private final List<Object> started = new ArrayList<>();
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);

    private final CompanyStore companyStore = new CompanyStore() {
        @Override public List<Company> list() { return List.copyOf(companies.values()); }
        @Override public Optional<Company> find(String id) { return Optional.ofNullable(companies.get(id)); }
        @Override public Company save(Company c) { companies.put(c.id(), c); return c; }
    };

    private Map<String, User> mine() {
        return users.computeIfAbsent(TenantContext.require(), k -> new LinkedHashMap<>());
    }

    private final UserStore userStore = new UserStore() {
        @Override public List<User> listUsers() { return List.copyOf(mine().values()); }
        @Override public Optional<User> findById(String id) { return Optional.ofNullable(mine().get(id)); }
        @Override public Optional<User> findByUsername(String n) {
            return mine().values().stream().filter(u -> u.username().equals(n)).findFirst();
        }
        @Override public Optional<User> findByPhone(String p) { return Optional.empty(); }
        @Override public Optional<User> findByExternalId(String e) { return Optional.empty(); }
        @Override public User save(User u) { mine().put(u.id(), u); return u; }
        @Override public void delete(String id) { mine().remove(id); }
    };

    private final CompanyService companyService = new CompanyService(companyStore, started::add);

    private OrganizationService service() {
        return new OrganizationService(companyService, userStore, encoder);
    }

    /** Nobody can register the platform operator's organization: its admin is made on the first start, once. */
    @Test
    void thePlatformOperatorIsMadeOnTheFirstStartAndCannotBeRegistered(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        OrganizationService orgs = service();
        assertThatThrownBy(() -> orgs.register("抢注", Company.DEFAULT_ID)).hasMessageContaining("保留词");

        Optional<String> password = orgs.ensureOperator();
        assertThat(password).isPresent();
        User admin = TenantContext.call(Company.DEFAULT_ID, () -> userStore.findByUsername(Company.DEFAULT_ID)).orElseThrow();
        assertThat(admin.roles()).contains("ADMIN");
        assertThat(encoder.matches(password.get(), admin.passwordHash())).isTrue();
        assertThat(orgs.ensureOperator()).as("only when it has nobody").isEmpty();

        java.nio.file.Path file = dir.resolve("data/operator-admin-password");
        OperatorAdmin.write(file, password.get());
        assertThat(java.nio.file.Files.readString(file).strip()).isEqualTo(password.get());
        assertThat(java.nio.file.Files.getPosixFilePermissions(file))
                .containsExactlyInAnyOrder(java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE);
    }

    @Test
    void anyoneRegistersAnOrganizationAndGetsItsAdminOnce() {
        OrganizationService orgs = service();
        OrganizationService.Registered r = orgs.register("欧科集团", "OKG");

        assertThat(r.org()).isEqualTo("okg");
        assertThat(r.username()).isEqualTo("okg");
        assertThat(r.password()).hasSizeGreaterThanOrEqualTo(12);
        assertThat(companies).containsKey("okg");
        assertThat(started).containsExactly(new CompanyStarted("okg")); // its start-up work runs now, not at restart
        User admin = TenantContext.call("okg", () -> userStore.findByUsername("okg")).orElseThrow();
        assertThat(admin.isAdmin()).isTrue();
        assertThat(admin.mustChangePassword()).isTrue();
        assertThat(encoder.matches(r.password(), admin.passwordHash())).isTrue(); // only the hash is kept

        // Both names are required; taken, reserved and malformed English names are refused.
        assertThatThrownBy(() -> orgs.register("另一家", "okg")).isInstanceOf(OrganizationService.ShortNameTakenException.class);
        assertThatThrownBy(() -> orgs.register("x", "admin")).hasMessageContaining("保留");
        assertThatThrownBy(() -> orgs.register("x", "9lives")).hasMessageContaining("小写字母");
        assertThatThrownBy(() -> orgs.register("x", " ")).hasMessageContaining("英文名");
        assertThatThrownBy(() -> orgs.register("", "acme")).hasMessageContaining("组织名称");

        // On a public server the host is named: registering first claims nothing.
        // A server can close registration.
        OrganizationService closed = new OrganizationService(companyService, userStore, encoder, false);
        assertThat(closed.registrationOpen()).isFalse();
        assertThatThrownBy(() -> closed.register("新公司", "newco")).isInstanceOf(OrganizationService.RegistrationClosedException.class);
        assertThat(companies).doesNotContainKey("newco");

    }

    @Test
    void theInitAdminIsCreatedOnceAndNeverReset() {
        OrganizationService orgs = service();
        assertThat(orgs.ensureInitAdmin("oryxwork", "oryxwork")).isTrue();
        assertThat(companies).containsOnlyKeys("oryxwork");
        User admin = TenantContext.call("oryxwork", () -> userStore.findByUsername("oryxwork")).orElseThrow();
        assertThat(admin.isAdmin()).isTrue();
        assertThat(admin.roles()).contains("ADMIN");
        assertThat(encoder.matches("oryxwork", admin.passwordHash())).isTrue();

        // The person changes their password; the next start must not reset it or duplicate anything.
        String changed = encoder.encode("a-new-password");
        TenantContext.run("oryxwork", () -> userStore.save(new User(admin.id(), admin.username(), admin.displayName(),
                admin.roles(), admin.enabled(), changed, admin.phone(), admin.externalId(), admin.source(),
                admin.createdAt(), admin.updatedAt(), false, admin.managerUserId(), admin.leftAt(), admin.email())));
        assertThat(orgs.ensureInitAdmin("oryxwork", "oryxwork")).isFalse();
        User after = TenantContext.call("oryxwork", () -> userStore.findByUsername("oryxwork")).orElseThrow();
        assertThat(after.id()).isEqualTo(admin.id());
        assertThat(after.passwordHash()).isEqualTo(changed);
        assertThat(encoder.matches("oryxwork", after.passwordHash())).isFalse();
        assertThat(TenantContext.call("oryxwork", () -> userStore.listUsers())).hasSize(1);
        assertThat(companies).containsOnlyKeys("oryxwork");
    }

    @Test
    void theInitAdminUsesTheConfiguredNameAndPasswordAndSkipsInvalidOnes() {
        OrganizationService orgs = service();
        assertThat(orgs.ensureInitAdmin("acme-boss", "s3cret-pass")).isTrue();
        assertThat(companies).containsOnlyKeys("acme-boss");
        User admin = TenantContext.call("acme-boss", () -> userStore.findByUsername("acme-boss")).orElseThrow();
        assertThat(admin.isAdmin()).isTrue();
        assertThat(encoder.matches("s3cret-pass", admin.passwordHash())).isTrue();

        // Invalid (uppercase, too short, empty) or reserved names are skipped: nothing is created.
        assertThat(orgs.ensureInitAdmin("OryxWork", "pw")).isFalse();
        assertThat(orgs.ensureInitAdmin("ab", "pw")).isFalse();
        assertThat(orgs.ensureInitAdmin("superagent", "pw")).isFalse();
        assertThat(orgs.ensureInitAdmin("admin", "pw")).isFalse();
        assertThat(orgs.ensureInitAdmin("", "pw")).isFalse();
        assertThat(companies).containsOnlyKeys("acme-boss");
        assertThat(TenantContext.call("acme-boss", () -> userStore.listUsers())).hasSize(1);
    }

    @Test
    void theInitAdminIsAddedToAnExistingCompanyWithoutOne() {
        OrganizationService orgs = service();
        java.time.Instant now = java.time.Instant.now();
        companies.put("acme", new Company("acme", "Acme", true, null, now, now));
        assertThat(orgs.ensureInitAdmin("acme", "pw")).isTrue();
        User admin = TenantContext.call("acme", () -> userStore.findByUsername("acme")).orElseThrow();
        assertThat(admin.isAdmin()).isTrue();
    }
}
