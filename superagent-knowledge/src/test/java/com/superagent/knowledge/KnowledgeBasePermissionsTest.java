package com.superagent.knowledge;

import com.superagent.api.knowledge.CreateKnowledgeBaseRequest;
import com.superagent.api.knowledge.UpdateKnowledgeBaseRequest;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.knowledge.KnowledgeAdapter;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseKind;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.permission.Subject;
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

/** By default every member views a knowledge base and administrators manage it; rules can only take that away. */
class KnowledgeBasePermissionsTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private final KnowledgeSearchServiceTest.Bases store = new KnowledgeSearchServiceTest.Bases();
    private final Map<String, PermissionRule> rules = new LinkedHashMap<>();
    private PermissionService permissions;
    private KnowledgeBaseService service;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        store.save(KnowledgeBase.builtin(NOW));
        store.save(new KnowledgeBase("kb1", "飞书", KnowledgeBaseKind.MCP, "https://example.com/mcp", null, true,
                com.superagent.core.knowledge.KnowledgeAuthMode.OAUTH, "ok", null, NOW, NOW, NOW));

        KnowledgeBasePermissions access = new KnowledgeBasePermissions();
        ResourceTypeRegistry types = new ResourceTypeRegistry();
        types.register(access.knowledgeBaseResourceType());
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
        when(subjects.resolve("root")).thenReturn(new Subject("root", Set.of("ADMIN"), Set.of()));
        when(subjects.resolve("bob")).thenReturn(new Subject("bob", Set.of("USER"), Set.of("d1")));
        access.useEngine(permissions, subjects);

        var cipher = mock(SecretCipher.class);
        var adapters = new KnowledgeAdapters(List.of(new FakeAdapter("lightrag", KnowledgeAdapter.Access.BASE, Set.of())));
        var credentials = new KnowledgeCredentialService(store, cipher, new KnowledgeOAuthService(store, cipher), adapters);
        var tester = new KnowledgeMcpTester(store, new McpKnowledgeClient(credentials), adapters, credentials);
        service = new KnowledgeBaseService(store, tester, credentials, cipher, adapters);
        service.setAccess(access);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void rule(String id, String action, String baseId, String subjectType, String subjectId, String effect) {
        rules.put(id, new PermissionRule(id, "acme", KnowledgeBasePermissions.TYPE, action, baseId, subjectType,
                subjectId, effect, "root", NOW, NOW));
        permissions.invalidate("acme");
    }

    @Test
    void byDefaultMembersViewAndAdministratorsManage() {
        assertThat(service.available("bob")).extracting(b -> b.id()).containsExactlyInAnyOrder("builtin", "kb1");
        assertThat(service.auths("bob")).extracting(a -> a.baseId()).containsExactly("kb1");
        assertThatThrownBy(() -> service.create(new CreateKnowledgeBaseRequest("x", "mcp", "https://example.com/mcp",
                null, "none"), "bob")).isInstanceOf(ForbiddenException.class);
        var made = service.create(new CreateKnowledgeBaseRequest("另一个", "mcp", "https://example.com/mcp",
                null, "none"), "root");
        assertThat(made.name()).isEqualTo("另一个");
        assertThat(service.update(made.id(), new UpdateKnowledgeBaseRequest("改名", null, null, null, null), "root").name())
                .isEqualTo("改名");
        service.delete(made.id(), "root");
    }

    @Test
    void rulesOnlyNarrowAndNeverReachBeyondTheDefault() {
        // Department d1 may not view kb1: bob no longer sees or authorises it, but keeps the built-in base.
        rule("r1", KnowledgeBasePermissions.VIEW, "kb1", PermissionRule.SUBJECT_DEPARTMENT, "d1", PermissionRule.DENY);
        assertThat(service.available("bob")).extracting(b -> b.id()).containsExactly("builtin");
        assertThat(service.auths("bob")).isEmpty();
        assertThatThrownBy(() -> service.authorize("kb1", "bob",
                new com.superagent.api.knowledge.AuthorizeKnowledgeBaseRequest("k", null)))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.select("agent", "a1", List.of("kb1"), "bob"))
                .isInstanceOf(ForbiddenException.class);

        // Even an administrator may be kept from managing; an allow can't make bob an administrator.
        rule("r2", KnowledgeBasePermissions.MANAGE, "*", PermissionRule.SUBJECT_ROLE, "ADMIN", PermissionRule.DENY);
        assertThatThrownBy(() -> service.create(new CreateKnowledgeBaseRequest("x", "mcp", "https://example.com/mcp",
                null, "none"), "root")).isInstanceOf(ForbiddenException.class);
        rule("r3", "*", "*", PermissionRule.SUBJECT_USER, "bob", PermissionRule.ALLOW);
        assertThatThrownBy(() -> service.create(new CreateKnowledgeBaseRequest("x", "mcp", "https://example.com/mcp",
                null, "none"), "bob")).isInstanceOf(ForbiddenException.class);
    }
}
