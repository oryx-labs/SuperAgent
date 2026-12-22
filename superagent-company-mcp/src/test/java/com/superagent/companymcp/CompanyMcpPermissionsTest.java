package com.superagent.companymcp;

import com.superagent.core.permission.Decision;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.core.tenant.TenantContext;
import com.superagent.permission.PermissionService;
import com.superagent.permission.ResourceTypeRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Tools by risk: an enabled read tool is open, write / destructive need a rule, a deny rule always wins. */
class CompanyMcpPermissionsTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private final Map<String, PermissionRule> rules = new LinkedHashMap<>();
    private PermissionService service;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        ResourceTypeRegistry types = new ResourceTypeRegistry();
        types.register(new CompanyMcpPermissions().companyMcpToolResourceType());
        service = new PermissionService(types, new PermissionRuleStore() {
            @Override public List<PermissionRule> list() { return List.copyOf(rules.values()); }
            @Override public Optional<PermissionRule> find(String id) { return Optional.ofNullable(rules.get(id)); }
            @Override public PermissionRule save(PermissionRule r) { rules.put(r.id(), r); return r; }
            @Override public void delete(String id) { rules.remove(id); }
        }, new PermissionProviderStore() {
            @Override public Optional<PermissionProviderConfig> find() { return Optional.empty(); }
            @Override public PermissionProviderConfig save(PermissionProviderConfig c) { return c; }
        });
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static PermissionRequest req(String tool, String risk, boolean enabled, Subject subject) {
        return new PermissionRequest(subject, CompanyMcpPermissions.INVOKE, new ResourceRef(
                CompanyMcpPermissions.TYPE, tool, Map.of("systemId", "s1", "risk", risk, "enabled", enabled)));
    }

    private void rule(String id, String tool, String subjectType, String subjectId, String effect) {
        rules.put(id, new PermissionRule(id, "acme", CompanyMcpPermissions.TYPE, CompanyMcpPermissions.INVOKE,
                tool, subjectType, subjectId, effect, "root", NOW, NOW));
        service.invalidate("acme");
    }

    @Test
    void readToolsAreOpenOnceEnabledAndWriteOrDestructiveToolsNeedARuleAndDenyWins() {
        Subject bob = new Subject("bob", Set.of("USER"), Set.of("d1"));
        assertThat(service.check(req("ticket_get", "read", true, bob)).allowed()).isTrue();
        assertThat(service.check(req("ticket_get", "read", false, bob)).allowed()).isFalse();
        assertThat(service.check(req("ticket_update", "write", true, bob)).allowed()).isFalse();
        assertThat(service.check(req("ticket_delete", "destructive", true, bob)).allowed()).isFalse();

        // A rule opens a write tool for a department; an explicit deny closes the read tool again.
        rule("r1", "ticket_update", PermissionRule.SUBJECT_DEPARTMENT, "d1", PermissionRule.ALLOW);
        assertThat(service.check(req("ticket_update", "write", true, bob)).allowed()).isTrue();
        rule("r2", "ticket_get", PermissionRule.SUBJECT_USER, "bob", PermissionRule.DENY);
        Decision denied = service.check(req("ticket_get", "read", true, bob));
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.ruleId()).isEqualTo("r2");
        assertThat(service.check(req("ticket_delete", "destructive", true, bob)).allowed()).isFalse();
    }
}
