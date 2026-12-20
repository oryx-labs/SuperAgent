package com.superagent.permission;

import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.permission.Subject;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Administering the company's permissions: validated rules that take effect at once, the source, the simulator. */
class PermissionAdminServiceTest {

    private static final String TOOL = "company_mcp.tool";

    private final Map<String, PermissionRule> rows = new LinkedHashMap<>();
    private final PermissionRuleStore rules = new PermissionRuleStore() {
        @Override public List<PermissionRule> list() { return List.copyOf(rows.values()); }
        @Override public Optional<PermissionRule> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public PermissionRule save(PermissionRule rule) { rows.put(rule.id(), rule); return rule; }
        @Override public void delete(String id) { rows.remove(id); }
    };
    private PermissionProviderConfig stored;
    private final PermissionProviderStore providers = new PermissionProviderStore() {
        @Override public Optional<PermissionProviderConfig> find() { return Optional.ofNullable(stored); }
        @Override public PermissionProviderConfig save(PermissionProviderConfig c) { stored = c; return c; }
    };
    private final SubjectResolver subjects = mock(SubjectResolver.class);
    private final AuditRecorder audit = mock(AuditRecorder.class);
    private PermissionAdminService admin;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        ResourceTypeRegistry types = new ResourceTypeRegistry();
        types.register(new ResourceType(TOOL, Set.of("invoke"), Set.of(), RelationResolver.NONE,
                (s, a, r, rel, c) -> "read".equals(r.attributes().get("risk"))
                        ? DefaultPolicy.Outcome.ALLOW : DefaultPolicy.Outcome.DENY));
        PermissionService service = new PermissionService(types, rules, providers);
        admin = new PermissionAdminService(service, rules, providers, types, subjects);
        admin.setAudit(audit);
        when(subjects.resolve("alice", null)).thenReturn(new Subject("alice", Set.of("USER"), Set.of("d1")));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void aRuleTakesEffectAtOnceAndIsAudited() {
        var write = Map.<String, Object>of("risk", "write");
        assertThat(admin.simulate("alice", null, TOOL, "ticketing_update", "invoke", write).decision().allowed())
                .isFalse();

        PermissionRule rule = admin.createRule(new PermissionAdminService.RuleInput(TOOL, "invoke", "ticketing_*",
                "department", "d1", "ALLOW"), "ada");
        assertThat(rule.subjectType()).isEqualTo("DEPARTMENT");
        assertThat(rule.effect()).isEqualTo("allow");
        assertThat(admin.simulate("alice", null, TOOL, "ticketing_update", "invoke", write).decision())
                .satisfies(d -> {
                    assertThat(d.allowed()).isTrue();
                    assertThat(d.ruleId()).isEqualTo(rule.id());
                });
        verify(audit).record(eq("ada"), eq("permission.rule.create"), eq("permission_rule"), eq(rule.id()),
                eq(null), anyString());

        admin.updateRule(rule.id(), new PermissionAdminService.RuleInput(TOOL, "invoke", "ticketing_*",
                "DEPARTMENT", "d1", "deny"), "ada");
        assertThat(admin.simulate("alice", null, TOOL, "ticketing_get", "invoke", Map.of("risk", "read"))
                .decision().allowed()).as("a deny overrides the read default").isFalse();

        admin.deleteRule(rule.id(), "ada");
        assertThat(admin.rules()).isEmpty();
        assertThat(admin.simulate("alice", null, TOOL, "ticketing_get", "invoke", Map.of("risk", "read"))
                .decision().allowed()).isTrue();
        assertThatThrownBy(() -> admin.deleteRule(rule.id(), "ada")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void invalidRulesAreRefused() {
        List<PermissionAdminService.RuleInput> bad = List.of(
                new PermissionAdminService.RuleInput("nope", "*", "*", "ALL", "", "allow"),
                new PermissionAdminService.RuleInput(TOOL, "delete", "*", "ALL", "", "allow"),
                new PermissionAdminService.RuleInput(TOOL, "*", "a b", "ALL", "", "allow"),
                new PermissionAdminService.RuleInput(TOOL, "*", "*", "TEAM", "x", "allow"),
                new PermissionAdminService.RuleInput(TOOL, "*", "*", "USER", "", "allow"),
                new PermissionAdminService.RuleInput(TOOL, "*", "*", "ALL", "", "maybe"));
        for (var input : bad) {
            assertThatThrownBy(() -> admin.createRule(input, "ada")).as(input.toString())
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(admin.rules()).isEmpty();

        // ALL ignores a subject id; blank action and resource mean any.
        PermissionRule r = admin.createRule(new PermissionAdminService.RuleInput(TOOL, "", "", "all", "x", "deny"),
                "ada");
        assertThat(r.subjectId()).isEmpty();
        assertThat(r.action()).isEqualTo("*");
        assertThat(r.resourceId()).isEqualTo("*");
    }

    @Test
    void theSourceKeepsAChosenSetOfIdentifiersAndExternalRulesAreReadOnly() {
        assertThat(admin.provider().mode()).isEqualTo("BUILTIN");
        PermissionProviderConfig saved = admin.saveProvider("builtin", List.of("email", "phone"), "ada");
        assertThat(saved.mode()).isEqualTo("BUILTIN");
        assertThat(PermissionAdminService.mappedIds(admin.provider())).containsExactly("email", "phone");

        assertThatThrownBy(() -> admin.saveProvider("EXTERNAL", List.of(), "ada"))
                .as("an external source needs an address").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> admin.saveProvider("BUILTIN", List.of("password"), "ada"))
                .isInstanceOf(IllegalArgumentException.class);

        // An external source (set up later) makes the built-in rules read-only.
        stored = new PermissionProviderConfig("acme", "EXTERNAL", "https://pdp.test", "BEARER", "c", 2000, 30000,
                false, null, "ada", null);
        assertThatThrownBy(() -> admin.createRule(new PermissionAdminService.RuleInput(TOOL, "*", "*", "ALL", "",
                "allow"), "ada")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anExternalSourceKeepsItsCredentialOnlyForTheSameAddress() {
        com.superagent.core.security.SecretCipher cipher = mock(com.superagent.core.security.SecretCipher.class);
        when(cipher.encrypt("s1")).thenReturn("c-1");
        when(cipher.encrypt("s2")).thenReturn("c-2");
        admin.setCipher(cipher);
        var in = new PermissionAdminService.ProviderInput("EXTERNAL", "http://10.0.0.5/decide", "BEARER", "s1",
                1500L, 10_000L, true, List.of("email"));
        PermissionProviderConfig saved = admin.saveProvider(in, "ada");
        assertThat(saved.external()).isTrue();
        assertThat(saved.secretCipher()).isEqualTo("c-1");
        assertThat(saved.timeoutMs()).isEqualTo(1500);
        assertThat(PermissionAdminService.secretSet(saved)).isTrue();

        // Same address, blank secret: the stored credential stays.
        assertThat(admin.saveProvider(new PermissionAdminService.ProviderInput("EXTERNAL", "http://10.0.0.5/decide",
                "BEARER", "", null, null, true, List.of()), "ada").secretCipher()).isEqualTo("c-1");
        // A new address needs the credential typed again.
        assertThatThrownBy(() -> admin.saveProvider(new PermissionAdminService.ProviderInput("EXTERNAL",
                "http://10.0.0.6/decide", "BEARER", "", null, null, true, List.of()), "ada"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(admin.saveProvider(new PermissionAdminService.ProviderInput("EXTERNAL", "http://10.0.0.6/decide",
                "BEARER", "s2", null, null, true, List.of()), "ada").secretCipher()).isEqualTo("c-2");

        // Plain http to an internal address without allowing it, metadata addresses, bad values: refused.
        assertThatThrownBy(() -> admin.saveProvider(new PermissionAdminService.ProviderInput("EXTERNAL",
                "http://10.0.0.6/decide", "BEARER", "s2", null, null, false, List.of()), "ada"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> admin.saveProvider(new PermissionAdminService.ProviderInput("EXTERNAL",
                "http://169.254.169.254/x", "NONE", null, null, null, true, List.of()), "ada"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> admin.saveProvider(new PermissionAdminService.ProviderInput("EXTERNAL",
                "https://pdp.example.com", "BASIC", "x", null, null, false, List.of()), "ada"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> admin.saveProvider(new PermissionAdminService.ProviderInput("EXTERNAL",
                "https://pdp.example.com", "NONE", null, 50L, null, false, List.of()), "ada"))
                .isInstanceOf(IllegalArgumentException.class);

        // Back to built-in drops the address and credential.
        PermissionProviderConfig builtin = admin.saveProvider("BUILTIN", List.of(), "ada");
        assertThat(builtin.endpoint()).isNull();
        assertThat(builtin.secretCipher()).isNull();
    }

    @Test
    void aPolicyPackExportsAndImportsIdempotentlyAndRejectsABadRuleWhole() {
        admin.createRule(new PermissionAdminService.RuleInput(TOOL, "invoke", "ticketing_*", "DEPARTMENT", "d1",
                "allow", "{\"risk\":\"write\"}"), "ada");
        var exported = admin.exportPolicy();
        assertThat(exported).singleElement()
                .satisfies(r -> {
                    assertThat(r.resourceId()).isEqualTo("ticketing_*");
                    assertThat(r.condition()).isEqualTo("{\"risk\":\"write\"}");
                });

        // Importing the same pack again skips the rule that is already there.
        var same = admin.importPolicy(PermissionAdminService.POLICY_VERSION, exported, "ada");
        assertThat(same.imported()).isZero();
        assertThat(same.skipped()).isEqualTo(1);

        // A new rule is added; a duplicate inside the pack is skipped; a bad rule rejects the whole pack.
        List<PermissionAdminService.RuleInput> pack = List.of(
                new PermissionAdminService.RuleInput(TOOL, "invoke", "tickets_*", "ROLE", "ADMIN", "allow", null),
                new PermissionAdminService.RuleInput(TOOL, "invoke", "tickets_*", "ROLE", "ADMIN", "allow", null),
                new PermissionAdminService.RuleInput(TOOL, "invoke", "x_*", "ROLE", "ADMIN", "deny", "{}"));
        assertThat(admin.importPolicy(PermissionAdminService.POLICY_VERSION, pack, "ada"))
                .satisfies(r -> {
                    assertThat(r.imported()).isEqualTo(2);
                    assertThat(r.skipped()).isEqualTo(1);
                });
        assertThatThrownBy(() -> admin.importPolicy(PermissionAdminService.POLICY_VERSION, List.of(
                new PermissionAdminService.RuleInput(TOOL, "invoke", "y_*", "ROLE", "ADMIN", "allow", null),
                new PermissionAdminService.RuleInput(TOOL, "invoke", "z_*", "ROLE", "ADMIN", "allow", "not json")),
                "ada")).isInstanceOf(IllegalArgumentException.class);
        assertThat(rows.values()).extracting(PermissionRule::resourceId).doesNotContain("y_*", "z_*");
    }
}
