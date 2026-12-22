package com.superagent.permission;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import com.superagent.core.permission.Decision;
import com.superagent.core.permission.Obligation;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A company's own PDP over HTTP: its decisions, fail-closed handling, the allow cache, the breaker and what is sent. */
class ExternalPdpClientTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer server;
    private final AtomicReference<String> reply = new AtomicReference<>("{\"decision\":\"allow\"}");
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicInteger delayMs = new AtomicInteger(0);
    private final AtomicInteger calls = new AtomicInteger();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> authHeaders = new CopyOnWriteArrayList<>();
    private ExternalPdpClient client;
    private String url;

    @BeforeEach
    void setUp() throws IOException {
        TenantContext.set("acme");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/decide", exchange -> {
            calls.incrementAndGet();
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            String key = exchange.getRequestHeaders().getFirst("X-API-Key");
            authHeaders.add(auth != null ? auth : key != null ? "key:" + key : "none");
            if (delayMs.get() > 0) {
                try {
                    Thread.sleep(delayMs.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] out = reply.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/decide";
        client = new ExternalPdpClient();
        SecretCipher cipher = mock(SecretCipher.class);
        when(cipher.decrypt("c-1")).thenReturn("s3cret");
        client.setCipher(cipher);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        TenantContext.clear();
    }

    private PermissionProviderConfig config(String auth, String secret, boolean allowPrivate, String mapped) {
        return new PermissionProviderConfig("acme", "EXTERNAL", url, auth, secret, 1000, 30_000, allowPrivate,
                mapped, "ada", null);
    }

    private static PermissionRequest request(String tool) {
        Subject s = new Subject("u1", Set.of("USER"), Set.of("d1"), Set.of("sales"),
                Map.of("phone", "+8613800000000", "email", "a@acme.test", "employeeId", "E1", "oidc", "sub-1"), "a1");
        return new PermissionRequest(s, "invoke", new ResourceRef("company_mcp.tool", tool,
                Map.of("systemId", "ticketing", "risk", "read")), Map.of("runKind", "chat"));
    }

    @Test
    void sendsTheQuestionWithOnlyTheChosenIdentifiersAndReadsTheDecision() throws IOException {
        reply.set("{\"decision\":\"allow\",\"reason\":\"销售部可查\",\"ttlSeconds\":60,"
                + "\"obligations\":[{\"type\":\"max_result_bytes\",\"value\":4000},{\"type\":\"spy\",\"value\":1}]}");
        Decision d = client.decide("acme", config("BEARER", "c-1", true, "email,sso"), request("t1"), "member");
        assertThat(d.allowed()).isTrue();
        assertThat(d.source()).isEqualTo(Decision.SOURCE_EXTERNAL);
        assertThat(d.reason()).isEqualTo("销售部可查");
        assertThat(d.obligations()).containsExactly(Obligation.maxResultBytes(4000)); // unknown ones dropped
        assertThat(d.ttl().getSeconds()).as("capped by the company's cache limit").isEqualTo(30);
        assertThat(authHeaders).containsExactly("Bearer s3cret");

        JsonNode sent = JSON.readTree(bodies.get(0));
        assertThat(sent.path("companyId").asText()).isEqualTo("acme");
        assertThat(sent.path("action").asText()).isEqualTo("invoke");
        assertThat(sent.path("subject").path("id").asText()).isEqualTo("u1");
        assertThat(sent.path("subject").path("externalIds").has("email")).isTrue();
        assertThat(sent.path("subject").path("externalIds").has("oidc")).isTrue();
        assertThat(sent.path("subject").path("externalIds").has("phone")).as("not chosen").isFalse();
        assertThat(sent.path("subject").path("externalIds").has("employeeId")).isFalse();
        assertThat(sent.path("subject").path("groups").get(0).asText()).isEqualTo("sales");
        assertThat(sent.path("agent").path("id").asText()).isEqualTo("a1");
        assertThat(sent.path("resource").path("attributes").path("systemId").asText()).isEqualTo("ticketing");
        assertThat(sent.path("resource").path("subjectRelation").asText()).isEqualTo("member");
        assertThat(sent.path("context").path("runKind").asText()).isEqualTo("chat");

        // The allow is cached: the same question isn't asked again until it expires or is cleared.
        client.decide("acme", config("BEARER", "c-1", true, "email,sso"), request("t1"), "member");
        assertThat(calls).hasValue(1);
        client.clear("acme");
        client.decide("acme", config("BEARER", "c-1", true, "email,sso"), request("t1"), "member");
        assertThat(calls).hasValue(2);

        // A deny is never cached.
        reply.set("{\"decision\":\"deny\",\"reason\":\"no\",\"ttlSeconds\":60}");
        assertThat(client.decide("acme", config("API_KEY", "c-1", true, ""), request("t2"), null).allowed()).isFalse();
        assertThat(client.decide("acme", config("API_KEY", "c-1", true, ""), request("t2"), null).allowed()).isFalse();
        assertThat(calls).hasValue(4);
        assertThat(authHeaders.get(3)).isEqualTo("key:s3cret");
    }

    @Test
    void anythingButAValidAnswerDenies() {
        PermissionProviderConfig cfg = config("NONE", null, true, "");
        for (String bad : List.of("not json", "[]", "{\"decision\":\"maybe\"}", "{}")) {
            reply.set(bad);
            client.clear("acme");
            Decision d = client.decide("acme", cfg, request("t1"), null);
            assertThat(d.allowed()).as(bad).isFalse();
            assertThat(d.reason()).contains("公司权限系统不可用");
        }
        reply.set("{\"decision\":\"allow\"}");
        status.set(500);
        client.clear("acme");
        assertThat(client.decide("acme", cfg, request("t1"), null).allowed()).isFalse();

        status.set(200);
        delayMs.set(1500); // over the 1s timeout
        client.clear("acme");
        assertThat(client.decide("acme", cfg, request("t1"), null)).satisfies(d -> {
            assertThat(d.allowed()).isFalse();
            assertThat(d.reason()).contains("超时");
        });

        // No credential configured for an auth type that needs one: denied without calling.
        delayMs.set(0);
        int before = calls.get();
        assertThat(client.decide("acme", config("BEARER", null, true, ""), request("t1"), null).allowed()).isFalse();
        assertThat(calls.get()).isEqualTo(before);
    }

    @Test
    void repeatedFailuresOpenTheBreakerAndAddressesAreChecked() {
        status.set(503);
        PermissionProviderConfig cfg = config("NONE", null, true, "");
        for (int i = 0; i < ExternalPdpClient.BREAKER_FAILURES; i++) {
            client.decide("acme", cfg, request("t" + i), null);
        }
        int before = calls.get();
        Decision d = client.decide("acme", cfg, request("t-next"), null);
        assertThat(d.allowed()).isFalse();
        assertThat(d.reason()).contains("熔断");
        assertThat(calls.get()).as("no call while the breaker is open").isEqualTo(before);
        assertThat(client.status("acme").open()).isTrue();
        assertThat(client.status("acme").lastError()).contains("503");
        assertThat(client.status("other").open()).as("per company").isFalse();

        // Plain http to a loopback address is refused unless internal addresses were explicitly allowed.
        client.clear("acme");
        status.set(200);
        before = calls.get();
        assertThat(client.decide("acme", config("NONE", null, false, ""), request("t1"), null).allowed()).isFalse();
        assertThat(calls.get()).isEqualTo(before);
        PermissionProviderConfig metadata = new PermissionProviderConfig("acme", "EXTERNAL",
                "http://169.254.169.254/latest", "NONE", null, 1000, 30000, true, "", null, null);
        assertThat(client.decide("acme", metadata, request("t1"), null).allowed()).isFalse();
    }

    @Test
    void batchesUncachedQuestionsIntoOneRequestAndFallsBackWhenThePdpRefuses() throws Exception {
        AtomicInteger batchCalls = new AtomicInteger();
        AtomicInteger singleCalls = new AtomicInteger();
        AtomicInteger batchStatus = new AtomicInteger(200);
        List<String> seen = new CopyOnWriteArrayList<>();
        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/decide", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(body);
            int status;
            String text;
            if (body.contains("\"requests\"")) {
                batchCalls.incrementAndGet();
                status = batchStatus.get();
                text = status == 200 ? "{\"decisions\":[{\"decision\":\"allow\",\"reason\":\"ok\"},"
                        + "{\"decision\":\"deny\",\"reason\":\"no\"}]}" : "{\"error\":\"no batch\"}";
            } else {
                singleCalls.incrementAndGet();
                status = 200;
                text = "{\"decision\":\"allow\"}";
            }
            byte[] out = text.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        stub.start();
        try {
            String u = "http://127.0.0.1:" + stub.getAddress().getPort() + "/decide";
            PermissionProviderConfig cfg = new PermissionProviderConfig("acme", "EXTERNAL", u, "NONE", null, 1000,
                    0, true, false, null, "ada", null);
            ExternalPdpClient c = new ExternalPdpClient();
            var asks = List.of(new ExternalPdpClient.Ask(request("t1"), "member"),
                    new ExternalPdpClient.Ask(request("t2"), "member"));
            var decisions = c.decideBatch("acme", cfg, asks);
            assertThat(decisions).extracting(Decision::allowed).containsExactly(true, false);
            assertThat(batchCalls).hasValue(1);
            assertThat(singleCalls).hasValue(0);
            JsonNode sent = JSON.readTree(seen.get(0));
            assertThat(sent.path("requests").size()).isEqualTo(2);
            assertThat(sent.path("requests").get(0).path("requestId").asText()).startsWith("dec_");

            // The PDP refuses the batch form: one by one answers the same questions, and batches are not tried for
            // a while (the next call goes straight to single requests).
            batchStatus.set(400);
            var again = c.decideBatch("acme", cfg, List.of(
                    new ExternalPdpClient.Ask(request("t3"), "member"),
                    new ExternalPdpClient.Ask(request("t4"), "member")));
            assertThat(again).extracting(Decision::allowed).containsExactly(true, true);
            assertThat(batchCalls).hasValue(2);
            assertThat(singleCalls).hasValue(2);
            c.decideBatch("acme", cfg, List.of(new ExternalPdpClient.Ask(request("t5"), "member"),
                    new ExternalPdpClient.Ask(request("t6"), "member")));
            assertThat(batchCalls).hasValue(2);
            assertThat(singleCalls).hasValue(4);
        } finally {
            stub.stop(0);
        }
    }

    @Test
    void presetProtocolsShapeTheRequestAndReadTheNativeAnswer() throws Exception {
        PermissionProviderConfig opa = new PermissionProviderConfig("acme", "EXTERNAL", url, "NONE", null, 1000,
                30000, true, false, null, "ada", null, "OPA");
        ObjectNode opaBody = ExternalPdpClient.body(opa, request("t1"), "member");
        assertThat(opaBody.path("input").path("action").asText()).isEqualTo("invoke");
        assertThat(ExternalPdpClient.parse("{\"result\":true}", opa).allowed()).isTrue();
        assertThat(ExternalPdpClient.parse("{\"result\":{\"allow\":false,\"reason\":\"no\"}}", opa))
                .satisfies(d -> {
                    assertThat(d.allowed()).isFalse();
                    assertThat(d.reason()).isEqualTo("no");
                });
        assertThatThrownBy(() -> ExternalPdpClient.parse("{\"result\":\"maybe\"}", opa))
                .isInstanceOf(ExternalPdpClient.PdpFailure.class);

        PermissionProviderConfig fga = new PermissionProviderConfig("acme", "EXTERNAL", url, "NONE", null, 1000,
                30000, true, false, null, "ada", null, "OPENFGA");
        ObjectNode fgaBody = ExternalPdpClient.body(fga, request("t1"), "owner");
        assertThat(fgaBody.path("tuple_key").path("user").asText()).isEqualTo("user:u1");
        assertThat(fgaBody.path("tuple_key").path("relation").asText()).isEqualTo("owner");
        assertThat(fgaBody.path("tuple_key").path("object").asText()).isEqualTo("company_mcp.tool:t1");
        assertThat(ExternalPdpClient.parse("{\"allowed\":true}", fga).allowed()).isTrue();
        assertThat(ExternalPdpClient.parse("{\"allowed\":false}", fga).allowed()).isFalse();
        assertThatThrownBy(() -> ExternalPdpClient.parse("{}", fga)).isInstanceOf(ExternalPdpClient.PdpFailure.class);

        PermissionProviderConfig cedar = new PermissionProviderConfig("acme", "EXTERNAL", url, "NONE", null, 1000,
                30000, true, false, null, "ada", null, "CEDAR");
        ObjectNode cedarBody = ExternalPdpClient.body(cedar, request("t1"), "member");
        assertThat(cedarBody.path("principal").asText()).isEqualTo("User::\"u1\"");
        assertThat(cedarBody.path("action").asText()).isEqualTo("Action::\"invoke\"");
        assertThat(cedarBody.path("resource").asText()).isEqualTo("company_mcp_tool::\"t1\"");
        assertThat(ExternalPdpClient.parse("{\"decision\":\"Allow\",\"diagnostics\":{\"reason\":[\"policy0\"]}}",
                cedar)).satisfies(d -> {
                    assertThat(d.allowed()).isTrue();
                    assertThat(d.reason()).isEqualTo("policy0");
                });
        assertThat(ExternalPdpClient.parse("{\"decision\":\"Deny\"}", cedar).allowed()).isFalse();
    }

    @Test
    void oauth2ClientCredentialsFetchesACachedTokenAndSendsItAsBearer() throws Exception {
        java.util.concurrent.atomic.AtomicInteger tokenCalls = new java.util.concurrent.atomic.AtomicInteger();
        List<String> tokenBodies = new CopyOnWriteArrayList<>();
        List<String> sentAuths = new CopyOnWriteArrayList<>();
        AtomicInteger tokenStatus = new AtomicInteger(200);
        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/token", exchange -> {
            tokenCalls.incrementAndGet();
            tokenBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int status = tokenStatus.get();
            String body = status == 200
                    ? "{\"access_token\":\"tok-1\",\"expires_in\":3600,\"token_type\":\"Bearer\"}" : "{}";
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        stub.createContext("/decide", exchange -> {
            exchange.getRequestBody().readAllBytes();
            sentAuths.add(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] out = "{\"decision\":\"allow\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        stub.start();
        try {
            String base = "http://127.0.0.1:" + stub.getAddress().getPort();
            PermissionProviderConfig cfg = new PermissionProviderConfig("acme", "EXTERNAL", base + "/decide",
                    "OAUTH2", "c-1", 1000, 30000, true, false, null, "ada", null, "STANDARD",
                    base + "/token", "cid", "perm");
            ExternalPdpClient c = new ExternalPdpClient();
            SecretCipher cipher = mock(SecretCipher.class);
            when(cipher.decrypt("c-1")).thenReturn("s3cret");
            c.setCipher(cipher);

            assertThat(c.decide("acme", cfg, request("t1"), null).allowed()).isTrue();
            assertThat(c.decide("acme", cfg, request("t2"), null).allowed()).isTrue();
            assertThat(tokenCalls).as("the token is cached until it expires").hasValue(1);
            assertThat(tokenBodies.get(0)).contains("grant_type=client_credentials", "client_id=cid",
                    "client_secret=s3cret", "scope=perm");
            assertThat(sentAuths).containsExactly("Bearer tok-1", "Bearer tok-1");
            assertThat(c.decide("acme", cfg, request("t3"), null).cached()).isFalse();

            // A failing token endpoint denies (fail-closed); clearing drops the cached token.
            c.clear("acme");
            tokenStatus.set(500);
            Decision denied = c.decide("acme", cfg, request("t4"), null);
            assertThat(denied.allowed()).isFalse();
            assertThat(denied.reason()).contains("OAuth2");
        } finally {
            stub.stop(0);
        }
    }
}
