package com.superagent.worker.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The upstream call is plain HTTP/1.1: the JDK client's default HTTP/2 sends an h2c upgrade on cleartext, and a
 * Tomcat upstream answers an upgrade request whose body is over maxSavePostSize (4 KB) with 413 Payload Too Large.
 */
class UpstreamProxyHttpVersionTest {

    @Test
    void upstreamCallDoesNotAskForH2cUpgrade() throws Exception {
        AtomicReference<String> upgrade = new AtomicReference<>();
        AtomicReference<String> connection = new AtomicReference<>();
        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/v1/messages", x -> {
            upgrade.set(x.getRequestHeaders().getFirst("Upgrade"));
            connection.set(x.getRequestHeaders().getFirst("Connection"));
            x.getRequestBody().readAllBytes();
            byte[] ok = "{\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}".getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(200, ok.length);
            try (OutputStream out = x.getResponseBody()) {
                out.write(ok);
            }
        });
        stub.start();
        try {
            FakeKeys keys = new FakeKeys();
            String base = "http://127.0.0.1:" + stub.getAddress().getPort();
            keys.pool("claude", "k1", base, "sk-1");
            UpstreamProxy proxy = new UpstreamProxy(keys, GatewayProxyTimeouts.TESTS);
            FakeKeys.Lease lease = keys.issue("claude", "claude-sonnet-4", base);

            int status = proxy.forward(lease.token(), "anthropic", "/v1/messages", "POST",
                    Map.of("Content-Type", "application/json"),
                    "{\"model\":\"claude-sonnet-4\",\"max_tokens\":8}".getBytes(StandardCharsets.UTF_8),
                    new ByteArrayOutputStream(), null);

            assertThat(status).isEqualTo(200);
            assertThat(upgrade.get()).as("no h2c upgrade header").isNull();
            assertThat(connection.get() == null ? "" : connection.get().toLowerCase()).doesNotContain("upgrade");
        } finally {
            stub.stop(0);
        }
    }
}
