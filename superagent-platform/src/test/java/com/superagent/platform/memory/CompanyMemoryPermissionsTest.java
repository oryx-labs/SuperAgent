package com.superagent.platform.memory;

import com.superagent.core.error.ForbiddenException;
import com.superagent.core.memory.MemoryEventStore;
import com.superagent.core.memory.MemoryFactStore;
import com.superagent.core.memory.MemorySummaryStore;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.permission.Subject;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.permission.PermissionService;
import com.superagent.permission.ResourceTypeRegistry;
import com.superagent.permission.SubjectResolver;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Company memory by default: every member reads, administrators write; rules can only take that away. */
class CompanyMemoryPermissionsTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private final Map<String, PermissionRule> rules = new LinkedHashMap<>();
    private PermissionService permissions;
    private CompanyMemoryPermissions access;
    private CompanyMemoryService memory;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        MemoryFactStore facts = mock(MemoryFactStore.class);
        when(facts.countActive(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString())).thenReturn(0);
        when(facts.save(org.mockito.ArgumentMatchers.any())).thenAnswer(i -> i.getArgument(0));
        when(facts.find(org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
        when(facts.list(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(List.of());
        MemorySummaryStore summaries = mock(MemorySummaryStore.class);
        when(summaries.find(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.empty());
        MemoryEventStore events = mock(MemoryEventStore.class);
        AgentStore agents = mock(AgentStore.class);
        ProjectStore projects = mock(ProjectStore.class);

        access = new CompanyMemoryPermissions();
        ResourceTypeRegistry types = new ResourceTypeRegistry();
        types.register(access.companyMemoryResourceType());
        permissions = new PermissionService(types, new PermissionRuleStore() {
            @Override public List<PermissionRule> list() { return List.copyOf(rules.values()); }
            @Override public Optional<PermissionRule> find(String id) { return Optional.ofNullable(rules.get(id)); }
            @Override public PermissionRule save(PermissionRule r) { rules.put(r.id(), r); return r; }
            @Override public void delete(String id) { rules.remove(id); }
        }, new PermissionProviderStore() {
            @Override public Optional<PermissionProviderConfig> find() { return Optional.empty(); }
            @Override public PermissionProviderConfig save(PermissionProviderConfig c) { return c; }
        });
        SubjectResolver subjects = mock(SubjectResolver.class);
        when(subjects.resolve("ada")).thenReturn(new Subject("ada", Set.of("USER", "ADMIN"), Set.of()));
        when(subjects.resolve("bob")).thenReturn(new Subject("bob", Set.of("USER"), Set.of("d1")));
        access.useEngine(permissions, subjects);
        memory = new CompanyMemoryService(facts, summaries, events, agents, projects, access);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void membersReadAndAdministratorsWriteUntilARuleSaysOtherwise() {
        assertThat(memory.canRead("bob")).isTrue();
        assertThat(memory.canRead("ada")).isTrue();
        assertThatThrownBy(() -> memory.add("bob", "工作约定", "金额保留两位")).isInstanceOf(ForbiddenException.class);
        assertThat(memory.add("ada", "工作约定", "金额保留两位")).isNotNull();

        rules.put("r1", new PermissionRule("r1", "acme", CompanyMemoryPermissions.TYPE, CompanyMemoryPermissions.READ,
                "acme", PermissionRule.SUBJECT_DEPARTMENT, "d1", PermissionRule.DENY, "ada", NOW, NOW));
        permissions.invalidate("acme");
        assertThat(memory.canRead("bob")).isFalse();
        assertThat(memory.canRead("ada")).isTrue();

        // An allow can't make bob a writer; a rule may keep administrators from writing.
        rules.put("r2", new PermissionRule("r2", "acme", CompanyMemoryPermissions.TYPE, CompanyMemoryPermissions.WRITE,
                "*", PermissionRule.SUBJECT_USER, "bob", PermissionRule.ALLOW, "ada", NOW, NOW));
        permissions.invalidate("acme");
        assertThatThrownBy(() -> memory.add("bob", "工作约定", "x")).isInstanceOf(ForbiddenException.class);

        rules.put("r3", new PermissionRule("r3", "acme", CompanyMemoryPermissions.TYPE, CompanyMemoryPermissions.WRITE,
                "*", PermissionRule.SUBJECT_ROLE, "ADMIN", PermissionRule.DENY, "ada", NOW, NOW));
        permissions.invalidate("acme");
        assertThatThrownBy(() -> memory.add("ada", "工作约定", "x")).isInstanceOf(ForbiddenException.class);
    }
}
