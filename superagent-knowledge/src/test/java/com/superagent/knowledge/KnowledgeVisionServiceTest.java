package com.superagent.knowledge;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The OpenAI-compatible vision call: the key and the image go out, the text and token counts come back. */
class KnowledgeVisionServiceTest {

    private HttpServer server;
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> request = new AtomicReference<>();
    private volatile String response = "{\"choices\":[{\"message\":{\"content\":\"部署步骤\\n先备份\"}}],"
            + "\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":9}}";
    private volatile int status = 200;
    private KnowledgeVisionService service;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        service = new KnowledgeVisionService(Embeddings.settings(), Embeddings.cipher());
        service.setEgress(com.superagent.core.net.EgressGuard.ANY); // the fake endpoint is on loopback
        service.save("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "gpt-4o-mini", "sk-test");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void theSavedKeyGoesOutWithTheImageAndTheAnswerComesBack() {
        assertThat(service.enabled()).isTrue();
        KnowledgeVisionService.Result result = service.describe(new byte[]{1, 2, 3}, "image/png");

        assertThat(result.model()).isEqualTo("gpt-4o-mini");
        assertThat(result.text()).isEqualTo("部署步骤\n先备份");
        assertThat(result.inputTokens()).isEqualTo(120);
        assertThat(result.outputTokens()).isEqualTo(9);
        assertThat(authorization.get()).isEqualTo("Bearer sk-test");
        assertThat(request.get()).contains("\"model\":\"gpt-4o-mini\"")
                .contains("data:image/png;base64,AQID");
    }

    @Test
    void anErrorStatusIsReportedWithoutTheUpstreamBodyAndABlankSaveTurnsItOff() {
        status = 401;
        response = "{\"error\":\"bad key\"}";
        assertThatThrownBy(() -> service.describe(new byte[]{1}, "image/png"))
                .hasMessageContaining("401").hasMessageNotContaining("bad key");

        assertThatThrownBy(() -> service.save("https://elsewhere.example/v1", "gpt-4o-mini", ""))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("重新填写");
        assertThat(service.config()).get().satisfies(c -> assertThat(c.url()).contains("127.0.0.1"));

        service.save("", "", "");
        assertThat(service.enabled()).as("cleared: images and scans stay by name only").isFalse();
    }
}
