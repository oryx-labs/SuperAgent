package com.superagent.storage.jdbc;

import com.superagent.core.permission.PermissionGroup;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Permission source, rules and synced groups are per company on PostgreSQL. */
@ExtendWith(InCompany.class)
class PermissionStoreTest {

    private final Instant now = Instant.parse("2026-12-19T10:00:00Z");

    @Test
    void providerRulesAndGroupsAreKeptPerCompany() {
        JdbcTemplate jdbc = PgTestDb.fresh("permission");
        PgPermissionProviderStore providers = new PgPermissionProviderStore(jdbc);
        PgPermissionRuleStore rules = new PgPermissionRuleStore(jdbc);
        PgPermissionGroupStore groups = new PgPermissionGroupStore(jdbc);

        assertThat(providers.find()).isEmpty();
        providers.save(new PermissionProviderConfig(null, PermissionProviderConfig.EXTERNAL,
                "https://pdp.acme.test/decide", "BEARER", "cipher-1", 1500, 20000, true,
                "{\"phone\":true}", "ada", now));
        assertThat(providers.find()).get().satisfies(c -> {
            assertThat(c.mode()).isEqualTo("EXTERNAL");
            assertThat(c.endpoint()).isEqualTo("https://pdp.acme.test/decide");
            assertThat(c.authType()).isEqualTo("BEARER");
            assertThat(c.secretCipher()).isEqualTo("cipher-1");
            assertThat(c.timeoutMs()).isEqualTo(1500);
            assertThat(c.cacheTtlMs()).isEqualTo(20000);
            assertThat(c.allowPrivate()).isTrue();
            assertThat(c.subjectMappingJson()).isEqualTo("{\"phone\":true}");
            assertThat(c.updatedBy()).isEqualTo("ada");
            assertThat(c.updatedAt()).isEqualTo(now);
        });
        // Saving again replaces the one row for the company.
        providers.save(new PermissionProviderConfig(null, "BUILTIN", null, null, null, 2000, 30000, false,
                null, "ada", now.plusSeconds(1)));
        assertThat(providers.find()).get().satisfies(c -> {
            assertThat(c.mode()).isEqualTo("BUILTIN");
            assertThat(c.endpoint()).isNull();
            assertThat(c.secretCipher()).isNull();
        });

        PermissionRule saved = rules.save(new PermissionRule("r1", null, "company_mcp.tool", "*", "ticketing_*",
                PermissionRule.SUBJECT_ROLE, "ADMIN", PermissionRule.ALLOW, "ada", now, now));
        assertThat(saved.companyId()).isEqualTo(InCompany.ID);
        rules.save(new PermissionRule("r2", null, "company_mcp.tool", "invoke", "*",
                PermissionRule.SUBJECT_ALL, "", PermissionRule.DENY, "ada", now, now.plusSeconds(1)));
        assertThat(rules.list()).extracting(PermissionRule::id).containsExactly("r1", "r2");
        assertThat(rules.find("r2")).get().satisfies(r -> {
            assertThat(r.action()).isEqualTo("invoke");
            assertThat(r.subjectType()).isEqualTo("ALL");
            assertThat(r.effect()).isEqualTo("deny");
        });
        // Updating keeps the created time; deleting removes it.
        rules.save(new PermissionRule("r1", null, "company_mcp.tool", "invoke", "ticketing_*",
                PermissionRule.SUBJECT_ROLE, "ADMIN", PermissionRule.DENY, "ada", now, now.plusSeconds(5)));
        assertThat(rules.find("r1")).get().satisfies(r -> {
            assertThat(r.effect()).isEqualTo("deny");
            assertThat(r.createdAt()).isEqualTo(now);
            assertThat(r.updatedAt()).isEqualTo(now.plusSeconds(5));
        });
        rules.delete("r2");
        assertThat(rules.list()).extracting(PermissionRule::id).containsExactly("r1");

        groups.saveGroup(new PermissionGroup("g1", null, "oidc", "sales", "Sales", now));
        groups.saveGroup(new PermissionGroup("g2", null, "scim", "qa", "QA", now));
        groups.replaceMembers("g1", List.of("u1", "u2", "u1"), now);
        assertThat(groups.groups()).extracting(PermissionGroup::id).containsExactly("g2", "g1"); // by name: QA, Sales
        assertThat(groups.membersOf("u1")).extracting(m -> m.groupId()).containsExactly("g1");
        assertThat(groups.membersOf("u2")).hasSize(1);
        assertThat(groups.members("g1")).containsExactly("u1", "u2");
        groups.replaceMembers("g1", List.of("u2"), now.plusSeconds(1)); // u1 removed
        assertThat(groups.membersOf("u1")).isEmpty();
        assertThat(groups.membersOf("u2")).hasSize(1);
        groups.deleteGroup("g2");
        assertThat(groups.groups()).extracting(PermissionGroup::id).containsExactly("g1");

        // Another company sees none of it and can reuse the same ids and keys.
        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(providers.find()).isEmpty();
            assertThat(rules.list()).isEmpty();
            assertThat(groups.groups()).isEmpty();
            assertThat(groups.membersOf("u1")).isEmpty();
            rules.save(new PermissionRule("r1", null, "company_mcp.tool", "*", "other_*",
                    PermissionRule.SUBJECT_USER, "u9", PermissionRule.ALLOW, "bob", now, now));
            groups.saveGroup(new PermissionGroup("g1", null, "oidc", "sales", "Sales other", now));
            assertThat(rules.find("r1")).get().satisfies(r -> assertThat(r.subjectId()).isEqualTo("u9"));
        });
        assertThat(rules.find("r1")).get().satisfies(r -> assertThat(r.subjectId()).isEqualTo("ADMIN"));
        assertThat(groups.groups()).extracting(PermissionGroup::name).containsExactly("Sales");
    }
}
