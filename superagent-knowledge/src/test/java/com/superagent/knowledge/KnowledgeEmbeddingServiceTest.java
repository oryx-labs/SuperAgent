package com.superagent.knowledge;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The OpenAI-compatible call: the saved key goes out, vectors come back, and a wrong dimension is an error. */
class KnowledgeEmbeddingServiceTest {

    private HttpServer server;
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> request = new AtomicReference<>();
    private volatile String response = "{\"data\":[{\"embedding\":[0.1,0.2]}]}";
    private volatile int status = 200;
    private KnowledgeEmbeddingService service;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        service = new KnowledgeEmbeddingService(Embeddings.settings(), Embeddings.cipher());
        service.setEgress(com.superagent.core.net.EgressGuard.ANY); // the fake endpoint is on loopback
        service.save("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "text-embedding-small", 2, "sk-test");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void theSavedKeyGoesOutAndTheVectorComesBack() {
        assertThat(service.enabled()).isTrue();
        assertThat(service.config()).get().satisfies(c -> {
            assertThat(c.model()).isEqualTo("text-embedding-small");
            assertThat(c.dim()).isEqualTo(2);
        });

        float[] vector = service.embed("部署步骤");
        assertThat(vector).containsExactly(0.1f, 0.2f);
        assertThat(authorization.get()).isEqualTo("Bearer sk-test");
        assertThat(request.get()).contains("\"model\":\"text-embedding-small\"").contains("\"部署步骤\"");
        // The key is stored encrypted, never in the setting as typed.
        assertThat(Embeddings.settings().all().get(KnowledgeEmbeddingService.SETTING)).isNull();
    }

    @Test
    void aWrongDimensionOrAnErrorStatusIsAnError() {
        response = "{\"data\":[{\"embedding\":[0.1,0.2,0.3]}]}";
        assertThatThrownBy(() -> service.embed("x")).hasMessageContaining("维度");

        status = 401;
        response = "{\"error\":\"bad key\"}";
        assertThatThrownBy(() -> service.embed("x")).hasMessageContaining("401")
                .hasMessageNotContaining("bad key"); // the upstream body is not echoed back

        service.save("", "", 0, "");
        assertThat(service.enabled()).as("cleared: text only").isFalse();
    }

    @Test
    void severalTextsComeBackInOrder() {
        response = "{\"data\":[{\"embedding\":[1,0]},{\"embedding\":[0,1]}]}";
        assertThat(service.embedAll(List.of("一", "二")).vectors()).containsExactly(new float[]{1, 0}, new float[]{0, 1});
    }
}
