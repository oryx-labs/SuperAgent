package com.superagent.permission;

import com.superagent.core.permission.Decision;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The built-in engine: deny over allow over resource default over deny; relations, wildcards, caching and fail-closed. */
class PermissionServiceTest {

    private static final String TOOL = "company_mcp.tool";
    private static final String PROJECT = "project";
    private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

    private static final class Rules implements PermissionRuleStore {
        final Map<String, PermissionRule> rows = new LinkedHashMap<>();

        @Override public List<PermissionRule> list() { return List.copyOf(rows.values()); }
        @Override public Optional<PermissionRule> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public PermissionRule save(PermissionRule rule) {
            PermissionRule stored = new PermissionRule(rule.id(), "acme", rule.resourceType(), rule.action(),
                    rule.resourceId(), rule.subjectType(), rule.subjectId(), rule.effect(), rule.createdBy(),
                    rule.createdAt() == null ? NOW : rule.createdAt(), rule.updatedAt() == null ? NOW : rule.updatedAt(),
                    rule.condition());
            rows.put(stored.id(), stored);
            return stored;
        }
        @Override public void delete(String id) { rows.remove(id); }
    }

    private static final class Providers implements PermissionProviderStore {
        final Map<String, PermissionProviderConfig> byCompany = new LinkedHashMap<>();

        @Override public Optional<PermissionProviderConfig> find() {
            return Optional.ofNullable(byCompany.get(TenantContext.require()));
        }
        @Override public PermissionProviderConfig save(PermissionProviderConfig config) {
            String company = TenantContext.require();
            PermissionProviderConfig stored = new PermissionProviderConfig(company, config.mode(), config.endpoint(),
                    config.authType(), config.secretCipher(), config.timeoutMs(), config.cacheTtlMs(),
                    config.allowPrivate(), config.localDeny(), config.subjectMappingJson(), config.updatedBy(),
                    config.updatedAt() == null ? NOW : config.updatedAt());
            byCompany.put(company, stored);
            return stored;
        }
    }

    private final Rules rules = new Rules();
    private final Providers providers = new Providers();
    private final ResourceTypeRegistry types = new ResourceTypeRegistry();
    private PermissionService service;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        types.register(new ResourceType(TOOL, Set.of("invoke"), Set.of(), RelationResolver.NONE,
                toolDefaultPolicy()));
        types.register(new ResourceType(PROJECT, Set.of("read", "update"),
                Set.of("owner", "member"), (subject, resource) -> switch (subject.userId()) {
                    case "owner1" -> "owner";
                    case "member1" -> "member";
                    default -> null;
                }, (subject, action, resource, relation, context) -> {
                    if ("owner".equals(relation)) {
                        return DefaultPolicy.Outcome.ALLOW;
                    }
                    if ("member".equals(relation)) {
                        return "read".equals(action) ? DefaultPolicy.Outcome.ALLOW : DefaultPolicy.Outcome.DENY;
                    }
                    return DefaultPolicy.Outcome.DENY;
                }));
        service = new PermissionService(types, rules, providers);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /** Read tools are open to everyone once enabled; write / destructive tools are closed unless a rule opens them. */
    private static DefaultPolicy toolDefaultPolicy() {
        return (subject, action, resource, relation, context) -> {
            Object risk = resource.attributes().get("risk");
            return "read".equals(risk) ? DefaultPolicy.Outcome.ALLOW : DefaultPolicy.Outcome.DENY;
        };
    }

    private static Subject subject(String userId, Set<String> roles) {
        return new Subject(userId, roles, Set.of("d1"), Set.of("g1"), Map.of("email", userId + "@acme.test"), null);
    }

    private static PermissionRequest toolRequest(Subject subject, String id, String risk) {
        return new PermissionRequest(subject, "invoke",
                new ResourceRef(TOOL, id, Map.of("risk", risk, "enabled", true)));
    }

    private void rule(String id, String resourceId, String action, String subjectType, String subjectId,
                      String effect) {
        rules.save(new PermissionRule(id, null, TOOL, action, resourceId, subjectType, subjectId, effect,
                "ada", NOW, NOW));
    }

    @Test
    void denyWinsOverAllowOverResourceDefault() {
        Subject alice = subject("alice", Set.of("USER", "ADMIN"));

        // No rule: the resource type's default decides (read open, write closed).
        assertThat(service.check(toolRequest(alice, "ticketing_get", "read")))
                .satisfies(d -> {
                    assertThat(d.allowed()).isTrue();
                    assertThat(d.source()).isEqualTo(Decision.SOURCE_BUILTIN);
                    assertThat(d.ruleId()).isNull();
                });
        assertThat(service.check(toolRequest(alice, "ticketing_update", "write")).allowed()).isFalse();

        // An explicit allow opens a write tool.
        rule("r1", "ticketing_update", "invoke", PermissionRule.SUBJECT_USER, "alice", PermissionRule.ALLOW);
        service.invalidate();
        assertThat(service.check(toolRequest(alice, "ticketing_update", "write")))
                .satisfies(d -> {
                    assertThat(d.allowed()).isTrue();
                    assertThat(d.ruleId()).isEqualTo("r1");
                });

        // A deny for one of the subject's roles wins over the user allow and over the read default.
        rule("r2", "ticketing_update", PermissionRule.ANY_ACTION, PermissionRule.SUBJECT_ROLE, "admin",
                PermissionRule.DENY);
        service.invalidate();
        assertThat(service.check(toolRequest(alice, "ticketing_update", "write")))
                .satisfies(d -> {
                    assertThat(d.allowed()).isFalse();
                    assertThat(d.ruleId()).isEqualTo("r2");
                });

        // A deny on all tools matches a read default too.
        rule("r3", "*", "invoke", PermissionRule.SUBJECT_ALL, "", PermissionRule.DENY);
        service.invalidate();
        assertThat(service.check(toolRequest(alice, "ticketing_get", "read")).allowed()).isFalse();
    }

    @Test
    void rulesMatchSubjectTypesActionsAndResourceWildcards() {
        Subject alice = new Subject("alice", Set.of("ADMIN"), Set.of("d1"), Set.of("g1"), Map.of(), "a1");
        rule("u", "t_user", "*", PermissionRule.SUBJECT_USER, "alice", PermissionRule.ALLOW);
        rule("d", "t_dept", "*", PermissionRule.SUBJECT_DEPARTMENT, "d1", PermissionRule.ALLOW);
        rule("g", "t_group", "*", PermissionRule.SUBJECT_GROUP, "g1", PermissionRule.ALLOW);
        rule("a", "t_agent", "*", PermissionRule.SUBJECT_AGENT, "a1", PermissionRule.ALLOW);
        rule("r", "t_role", "*", PermissionRule.SUBJECT_ROLE, "admin", PermissionRule.ALLOW); // case-insensitive
        rule("w", "ticketing_*", "*", PermissionRule.SUBJECT_USER, "alice", PermissionRule.ALLOW);
        rule("other", "other_*", "*", PermissionRule.SUBJECT_USER, "carol", PermissionRule.ALLOW);
        rule("act", "t_act", "read", PermissionRule.SUBJECT_USER, "alice", PermissionRule.ALLOW);

        assertThat(service.check(toolRequest(alice, "t_user", "write")).allowed()).isTrue();
        assertThat(service.check(toolRequest(alice, "t_dept", "write")).allowed()).isTrue();
        assertThat(service.check(toolRequest(alice, "t_group", "write")).allowed()).isTrue();
        assertThat(service.check(toolRequest(alice, "t_agent", "write")).allowed()).isTrue();
        assertThat(service.check(toolRequest(alice, "t_role", "write")).allowed()).isTrue();
        assertThat(service.check(toolRequest(alice, "ticketing_get", "write")).allowed()).isTrue();
        assertThat(service.check(toolRequest(alice, "other_get", "write")).allowed()).isFalse();
        assertThat(service.check(toolRequest(alice, "t_act", "write")).allowed()).isFalse(); // rule is for read only

        // Each subject type matches only the matching subject.
        Subject bob = new Subject("bob", Set.of("USER"), Set.of("d2"), Set.of("g2"), Map.of(), null);
        for (String id : List.of("t_user", "t_dept", "t_group", "t_agent", "t_role", "ticketing_get")) {
            assertThat(service.check(toolRequest(bob, id, "write")).allowed()).as(id).isFalse();
        }
    }

    @Test
    void relationsAndTheResourceDefaultDecide() {
        PermissionRequest ownerUpdate = new PermissionRequest(new Subject("owner1", Set.of("USER"), Set.of()),
                "update", new ResourceRef(PROJECT, "p1"));
        PermissionRequest memberRead = new PermissionRequest(new Subject("member1", Set.of("USER"), Set.of()),
                "read", new ResourceRef(PROJECT, "p1"));
        PermissionRequest memberUpdate = new PermissionRequest(new Subject("member1", Set.of("USER"), Set.of()),
                "update", new ResourceRef(PROJECT, "p1"));
        PermissionRequest strangerRead = new PermissionRequest(new Subject("bob", Set.of("USER"), Set.of()),
                "read", new ResourceRef(PROJECT, "p1"));

        assertThat(service.check(ownerUpdate).allowed()).isTrue();
        assertThat(service.check(memberRead).allowed()).isTrue();
        assertThat(service.check(memberUpdate).allowed()).isFalse();
        assertThat(service.check(strangerRead).allowed()).isFalse();

        // A caller can't claim a relation: a context entry saying "owner" changes nothing for a stranger.
        PermissionRequest claimed = new PermissionRequest(new Subject("bob", Set.of("USER"), Set.of()), "read",
                new ResourceRef(PROJECT, "p1"), Map.of("relation", "owner"));
        assertThat(service.check(claimed).allowed()).isFalse();

        // An abstaining default is a deny.
        types.register(new ResourceType("note", Set.of("read"), DefaultPolicy.of(DefaultPolicy.Outcome.ABSTAIN)));
        Decision d = service.check(new PermissionRequest(new Subject("u1", Set.of(), Set.of()), "read",
                new ResourceRef("note", "n1")));
        assertThat(d.allowed()).isFalse();
        assertThat(d.reason()).contains("默认拒绝");
    }

    @Test
    void unknownInputsAndMissingCompanyFailClosed() {
        Subject alice = subject("alice", Set.of("USER"));
        assertThat(service.check(new PermissionRequest(alice, "invoke", new ResourceRef("nope", "x"))))
                .satisfies(d -> {
                    assertThat(d.allowed()).isFalse();
                    assertThat(d.source()).isEqualTo(Decision.SOURCE_HARD);
                    assertThat(d.reason()).contains("未知资源类型");
                });
        assertThat(service.check(new PermissionRequest(alice, "delete", new ResourceRef(TOOL, "t1"))))
                .satisfies(d -> {
                    assertThat(d.allowed()).isFalse();
                    assertThat(d.source()).isEqualTo(Decision.SOURCE_HARD);
                });
        assertThat(service.check(new PermissionRequest(null, "invoke", new ResourceRef(TOOL, "t1"))).allowed())
                .isFalse();
        assertThat(service.check(new PermissionRequest(alice, "invoke", new ResourceRef(TOOL, ""))).allowed())
                .isFalse();

        TenantContext.clear();
        assertThatThrownBy(() -> service.check(toolRequest(alice, "ticketing_get", "read")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void decisionsAreCachedUntilInvalidatedAndExternalModeDenies() {
        Subject alice = subject("alice", Set.of("USER"));
        PermissionRequest write = toolRequest(alice, "ticketing_update", "write");
        assertThat(service.check(write).allowed()).isFalse();

        rule("r1", "ticketing_update", "invoke", PermissionRule.SUBJECT_USER, "alice", PermissionRule.ALLOW);
        assertThat(service.check(write).allowed()).as("cached until invalidated").isFalse();
        assertThat(service.explain(write).allowed()).as("explain reads fresh rules").isTrue();
        assertThat(service.check(write).allowed()).isTrue();
        service.invalidate();
        assertThat(service.check(write).allowed()).isTrue();

        // External mode without an external provider denies everything (fail-closed).
        providers.save(new PermissionProviderConfig(null, PermissionProviderConfig.EXTERNAL, "https://pdp.test/decide",
                "BEARER", "cipher", 2000, 30000, false, null, "ada", NOW));
        service.invalidate();
        assertThat(service.check(toolRequest(alice, "ticketing_get", "read")))
                .satisfies(d -> {
                    assertThat(d.allowed()).isFalse();
                    assertThat(d.source()).isEqualTo(Decision.SOURCE_EXTERNAL);
                });
        providers.save(PermissionProviderConfig.builtin("acme"));
        service.invalidate();
        assertThat(service.check(toolRequest(alice, "ticketing_get", "read")).allowed()).isTrue();

        // Batch returns one decision per request, in order.
        List<Decision> batch = service.checkBatch(List.of(toolRequest(alice, "ticketing_get", "read"), write));
        assertThat(batch).extracting(Decision::allowed).containsExactly(true, true);
    }

    @Test
    void rulesCanCarryConditionsThatMustMatchTheContextOrResourceAttributes() {
        Subject alice = subject("alice", Set.of("USER"));
        rules.save(new PermissionRule("c1", null, TOOL, "invoke", "*", PermissionRule.SUBJECT_USER, "alice",
                PermissionRule.ALLOW, "ada", NOW, NOW, "{\"risk\":\"write\",\"runKind\":\"chat\"}"));
        service.invalidate();
        PermissionRequest chat = new PermissionRequest(alice, "invoke",
                new ResourceRef(TOOL, "ticketing_update", Map.of("risk", "write")), Map.of("runKind", "chat"));
        PermissionRequest task = new PermissionRequest(alice, "invoke",
                new ResourceRef(TOOL, "ticketing_update", Map.of("risk", "write")), Map.of("runKind", "task"));

        // The rule matches only when the resource attribute and the context agree.
        assertThat(service.check(chat).allowed()).isTrue();
        assertThat(service.check(task).allowed()).isFalse();

        // A list value matches any one of them; a deny's condition is honoured the same way.
        rules.save(new PermissionRule("c2", null, TOOL, "invoke", "*", PermissionRule.SUBJECT_USER, "alice",
                PermissionRule.DENY, "ada", NOW, NOW, "{\"runKind\":[\"task\",\"superagent\"]}"));
        service.invalidate();
        assertThat(service.check(chat).allowed()).isTrue();
        assertThat(service.check(task).allowed()).isFalse();
    }

    @Test
    void batchInExternalModeAsksOnceAndStillAppliesLocalDenyRules() throws Exception {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/decide", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.incrementAndGet();
            String text = body.contains("\"requests\"")
                    ? "{\"decisions\":[{\"decision\":\"allow\"},{\"decision\":\"allow\"}]}"
                    : "{\"decision\":\"allow\"}";
            byte[] out = text.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/decide";
            service.setExternal(new ExternalPdpClient());
            Subject member = subject("member1", Set.of("USER"));
            rules.save(new PermissionRule("d2", null, PROJECT, "read", "p2", PermissionRule.SUBJECT_USER,
                    "member1", PermissionRule.DENY, "ada", NOW, NOW));
            providers.save(new PermissionProviderConfig(null, PermissionProviderConfig.EXTERNAL, url, "NONE",
                    null, 1000, 0, true, true, null, "ada", NOW));
            service.invalidate();
            List<Decision> batch = service.checkBatch(List.of(
                    new PermissionRequest(member, "read", new ResourceRef(PROJECT, "p1")),
                    new PermissionRequest(member, "read", new ResourceRef(PROJECT, "p2"))));
            assertThat(batch).extracting(Decision::allowed).containsExactly(true, false);
            assertThat(batch.get(1).source()).isEqualTo(Decision.SOURCE_BUILTIN);
            assertThat(calls).hasValue(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void everyCheckIsRecordedButTheSimulatorIsNot() {
        java.util.List<String> records = new java.util.concurrent.CopyOnWriteArrayList<>();
        service.setAudit((company, request, decision, ms) -> records.add(company + "|" + decision.allowed() + "|"
                + decision.source() + "|" + decision.ruleId() + "|" + decision.cached() + "|" + (ms >= 0)));
        rule("r1", "ticketing_update", "invoke", PermissionRule.SUBJECT_USER, "alice", PermissionRule.DENY);
        service.invalidate();
        Subject alice = subject("alice", Set.of("USER"));

        assertThat(service.check(toolRequest(alice, "ticketing_get", "read")).allowed()).isTrue();
        assertThat(service.check(toolRequest(alice, "ticketing_update", "write")).allowed()).isFalse();
        assertThat(records).containsExactly("acme|true|builtin|null|false|true", "acme|false|builtin|r1|false|true");

        // The administrator's simulator reads the rules but leaves no decision record behind.
        assertThat(service.explain(toolRequest(alice, "ticketing_get", "read")).allowed()).isTrue();
        assertThat(records).hasSize(2);

        // A batch records one decision per request.
        service.checkBatch(List.of(toolRequest(alice, "ticketing_get", "read"),
                toolRequest(alice, "ticketing_update", "write")));
        assertThat(records).hasSize(4);
    }

    @Test
    void anExternalPdpCanBeSupplementedByLocalDenyRulesOnly() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/decide", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] out = "{\"decision\":\"allow\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/decide";
            ExternalPdpClient client = new ExternalPdpClient();
            service.setExternal(client);
            Subject member = subject("member1", Set.of("USER"));
            PermissionRequest request = new PermissionRequest(member, "read", new ResourceRef(PROJECT, "p1"));

            // A built-in allow rule never opens anything while the company's PDP decides.
            rules.save(new PermissionRule("allow1", null, PROJECT, "read", "*", PermissionRule.SUBJECT_USER,
                    "member1", PermissionRule.ALLOW, "ada", NOW, NOW));
            rules.save(new PermissionRule("deny1", null, PROJECT, "read", "*", PermissionRule.SUBJECT_USER,
                    "member1", PermissionRule.DENY, "ada", NOW, NOW));
            providers.save(new PermissionProviderConfig(null, PermissionProviderConfig.EXTERNAL, url, "NONE",
                    null, 1000, 0, true, true, null, "ada", NOW));
            service.invalidate();
            // Mixed mode: the PDP's allow still meets the built-in deny.
            assertThat(service.check(request))
                    .satisfies(d -> {
                        assertThat(d.allowed()).isFalse();
                        assertThat(d.source()).isEqualTo(Decision.SOURCE_BUILTIN);
                        assertThat(d.ruleId()).isEqualTo("deny1");
                    });

            // Off (the default): the PDP's answer stands and local rules don't take part.
            providers.save(new PermissionProviderConfig(null, PermissionProviderConfig.EXTERNAL, url, "NONE",
                    null, 1000, 0, true, false, null, "ada", NOW));
            service.invalidate();
            assertThat(service.check(request))
                    .satisfies(d -> {
                        assertThat(d.allowed()).isTrue();
                        assertThat(d.source()).isEqualTo(Decision.SOURCE_EXTERNAL);
                    });
        } finally {
            server.stop(0);
        }
    }
}
