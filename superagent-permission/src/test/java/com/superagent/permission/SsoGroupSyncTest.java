package com.superagent.permission;

import com.superagent.core.permission.PermissionGroup;
import com.superagent.core.permission.PermissionGroupMember;
import com.superagent.core.permission.PermissionGroupStore;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.core.permission.SubjectChanged;
import com.superagent.core.tenant.EmployeeLeft;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.SsoGroupsReported;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Groups an identity provider vouches for at sign-in, and identity changes taking effect on decisions at once. */
class SsoGroupSyncTest {

    private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

    private final Map<String, PermissionGroup> groupRows = new LinkedHashMap<>();
    private final Map<String, Set<String>> memberRows = new LinkedHashMap<>();
    private final PermissionGroupStore groups = new PermissionGroupStore() {
        @Override public List<PermissionGroup> groups() { return List.copyOf(groupRows.values()); }
        @Override public PermissionGroup saveGroup(PermissionGroup g) { groupRows.put(g.id(), g); return g; }
        @Override public void deleteGroup(String id) { groupRows.remove(id); memberRows.remove(id); }
        @Override public List<PermissionGroupMember> membersOf(String userId) {
            List<PermissionGroupMember> out = new ArrayList<>();
            memberRows.forEach((g, users) -> {
                if (users.contains(userId)) {
                    out.add(new PermissionGroupMember("acme", g, userId, NOW));
                }
            });
            return out;
        }
        @Override public List<String> members(String groupId) {
            return List.copyOf(memberRows.getOrDefault(groupId, Set.of()));
        }
        @Override public void replaceMembers(String groupId, Collection<String> userIds, Instant at) {
            memberRows.put(groupId, new LinkedHashSet<>(userIds));
        }
    };

    private final Map<String, PermissionRule> ruleRows = new LinkedHashMap<>();
    private final PermissionRuleStore rules = new PermissionRuleStore() {
        @Override public List<PermissionRule> list() { return List.copyOf(ruleRows.values()); }
        @Override public Optional<PermissionRule> find(String id) { return Optional.ofNullable(ruleRows.get(id)); }
        @Override public PermissionRule save(PermissionRule r) { ruleRows.put(r.id(), r); return r; }
        @Override public void delete(String id) { ruleRows.remove(id); }
    };
    private final PermissionProviderStore providers = new PermissionProviderStore() {
        @Override public Optional<PermissionProviderConfig> find() { return Optional.empty(); }
        @Override public PermissionProviderConfig save(PermissionProviderConfig c) { return c; }
    };

    private PermissionService service;
    private SsoGroupSync sync;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        ResourceTypeRegistry types = new ResourceTypeRegistry();
        types.register(new ResourceType("doc", Set.of("read"), DefaultPolicy.DENY));
        service = new PermissionService(types, rules, providers);
        sync = new SsoGroupSync(groups, service);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private Set<String> groupNamesOf(String userId) {
        Set<String> names = new LinkedHashSet<>();
        groups.membersOf(userId).forEach(m -> names.add(groupRows.get(m.groupId()).externalId()));
        return names;
    }

    @Test
    void eachSignInReplacesWhatThatProviderSaidAndLeavesOthersAlone() {
        sync.onReported(new SsoGroupsReported("acme", "u1", "oidc", List.of("sales", "eng", " ", "eng")));
        sync.onReported(new SsoGroupsReported("acme", "u2", "oidc", List.of("sales")));
        assertThat(groupNamesOf("u1")).containsExactlyInAnyOrder("sales", "eng");
        assertThat(groups.groups()).allSatisfy(g -> assertThat(g.source()).isEqualTo("sso:oidc"));
        assertThat(groups.groups()).hasSize(2);

        // Another source's group isn't touched by this provider's next sign-in.
        sync.sync("scim", "u1", List.of("finance"));
        sync.onReported(new SsoGroupsReported("acme", "u1", "oidc", List.of("eng")));
        assertThat(groupNamesOf("u1")).containsExactlyInAnyOrder("eng", "finance");
        String salesId = SsoGroupSync.groupId("sso:oidc", "sales");
        assertThat(groups.members(salesId)).containsExactly("u2"); // u1 left, u2 stays

        // The same name from another provider is another group.
        assertThat(SsoGroupSync.groupId("sso:oidc", "sales")).isNotEqualTo(SsoGroupSync.groupId("scim", "sales"));

        // An empty list from the provider removes its groups.
        sync.onReported(new SsoGroupsReported("acme", "u1", "oidc", List.of()));
        assertThat(groupNamesOf("u1")).containsExactly("finance");
    }

    @Test
    void aGroupChangeOrAnIdentityEventTakesEffectAtOnce() {
        ruleRows.put("r1", new PermissionRule("r1", "acme", "doc", "*", "*", PermissionRule.SUBJECT_GROUP,
                SsoGroupSync.groupId("sso:oidc", "sales"), PermissionRule.ALLOW, "ada", NOW, NOW));
        PermissionRequest read = new PermissionRequest(
                new Subject("u1", Set.of("USER"), Set.of(), Set.of(SsoGroupSync.groupId("sso:oidc", "sales")),
                        Map.of(), null), "read", new ResourceRef("doc", "d1"));
        assertThat(service.check(read).allowed()).isTrue();

        // A rule change seen only after an identity event: cached until then.
        ruleRows.clear();
        assertThat(service.check(read).allowed()).as("still cached").isTrue();
        SubjectChangeListener listener = new SubjectChangeListener(service);
        listener.onSubjectChanged(new SubjectChanged("acme", "u1", "profile"));
        assertThat(service.check(read).allowed()).isFalse();

        ruleRows.put("r2", new PermissionRule("r2", "acme", "doc", "*", "*", PermissionRule.SUBJECT_USER, "u1",
                PermissionRule.ALLOW, "ada", NOW, NOW));
        listener.onLeft(new EmployeeLeft("acme", "u1"));
        assertThat(service.check(read).allowed()).isTrue();

        // A group sync that changes membership invalidates by itself.
        ruleRows.clear();
        sync.onReported(new SsoGroupsReported("acme", "u1", "oidc", List.of("sales")));
        assertThat(service.check(read).allowed()).isFalse();
    }
}
