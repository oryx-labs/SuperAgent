package com.superagent.knowledge;

import com.superagent.core.apikey.ApiKey;
import com.superagent.core.apikey.ApiKeyStore;
import com.superagent.core.net.EgressDeniedException;
import com.superagent.core.provider.ModelRouter;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.platform.apikey.ApiKeyService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The OpenAI-compatible call on the company's API key pool: the model is chosen here, the endpoint and key come from the pool. */
class KnowledgeEmbeddingServiceTest {

    private static final String DEFAULT_MODEL = "text-embedding-small";

    private HttpServer server;
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> request = new AtomicReference<>();
    private volatile String response = "{\"data\":[{\"embedding\":[0.1,0.2]}]}";
    private volatile int status = 200;
    private SystemSettingStore settings;
    private List<ApiKey> keyRows;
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
        settings = Embeddings.settings();
        SecretCipher cipher = Embeddings.cipher();
        ApiKeyStore store = new ApiKeyStore() {
            @Override public List<ApiKey> list() { return keyRows; }
            @Override public Optional<ApiKey> find(String id) {
                return keyRows.stream().filter(k -> k.id().equals(id)).findFirst();
            }
            @Override public ApiKey save(ApiKey key) { keyRows = List.of(key); return key; }
            @Override public void delete(String id) { keyRows = List.of(); }
        };
        keyRows = List.of(new ApiKey("k1", "pool", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                null, cipher.encrypt("sk-test"), false, true, 1, ApiKey.OK, null, null, Instant.now(), Instant.now()));
        service = new KnowledgeEmbeddingService(settings);
        service.setKeys(new ApiKeyService(store, cipher));
        service.setModels(new ModelRouter() {
            @Override public Optional<ModelChoice> cheapest() { return Optional.empty(); }
            @Override public List<String> chatModels() { return List.of(DEFAULT_MODEL, "another-model"); }
            @Override public void reportFailure(String model, String error) { }
            @Override public Optional<String> recommendedModel(String tier) {
                return "standard".equals(tier) ? Optional.of(DEFAULT_MODEL) : Optional.empty();
            }
        });
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void theDefaultModelAndThePoolsKeyAreUsed() {
        assertThat(service.chosenModel()).isNull();
        assertThat(service.defaultModel()).isEqualTo(DEFAULT_MODEL);
        assertThat(service.model()).isEqualTo(DEFAULT_MODEL);
        assertThat(service.config()).get().satisfies(c -> assertThat(c.model()).isEqualTo(DEFAULT_MODEL));

        float[] vector = service.embed("部署步骤");
        assertThat(vector).containsExactly(0.1f, 0.2f);
        assertThat(authorization.get()).isEqualTo("Bearer sk-test");
        assertThat(request.get()).contains("\"model\":\"" + DEFAULT_MODEL + "\"").contains("\"部署步骤\"");
        // Only the chosen model is stored here; the endpoint and key live in the API key pool.
        assertThat(settings.all().get(KnowledgeEmbeddingService.SETTING)).isNull();
    }

    @Test
    void theChosenModelWinsAndBlankGoesBackToTheDefault() {
        service.save("another-model");
        assertThat(service.chosenModel()).isEqualTo("another-model");
        assertThat(service.model()).isEqualTo("another-model");
        assertThat(settings.all().get(KnowledgeEmbeddingService.SETTING)).isEqualTo("another-model");

        service.save("  ");
        assertThat(service.chosenModel()).isNull();
        assertThat(service.model()).isEqualTo(DEFAULT_MODEL);

        // The old JSON configuration is not carried over.
        settings.put(KnowledgeEmbeddingService.SETTING, "{\"url\":\"https://old.example/v1\",\"model\":\"old\",\"dim\":2}");
        assertThat(service.chosenModel()).isNull();
        assertThat(service.model()).isEqualTo(DEFAULT_MODEL);
    }

    @Test
    void anErrorStatusIsAnErrorAndNoKeyMeansNoVectors() {
        status = 401;
        response = "{\"error\":\"bad key\"}";
        assertThatThrownBy(() -> service.embed("x")).hasMessageContaining("401")
                .hasMessageNotContaining("bad key"); // the upstream body is not echoed back

        keyRows = List.of(); // the company has no API key any more
        assertThat(service.enabled()).isFalse();
        assertThat(service.config()).isEmpty();
        assertThatThrownBy(() -> service.embed("x")).hasMessageContaining("API Key");
    }

    @Test
    void aLinkLocalOrNonHttpEndpointIsRefused() {
        keyRows = List.of(new ApiKey("k2", "metadata", "http://169.254.169.254/v1", null,
                Embeddings.cipher().encrypt("sk-test"), false, true, 1, ApiKey.OK, null, null, Instant.now(),
                Instant.now()));
        assertThatThrownBy(() -> service.embed("x")).isInstanceOf(EgressDeniedException.class);

        keyRows = List.of(new ApiKey("k3", "ftp", "ftp://example.com/v1", null,
                Embeddings.cipher().encrypt("sk-test"), false, true, 1, ApiKey.OK, null, null, Instant.now(),
                Instant.now()));
        assertThatThrownBy(() -> service.embed("x")).isInstanceOf(EgressDeniedException.class);
    }

    @Test
    void severalTextsComeBackInOrder() {
        response = "{\"data\":[{\"embedding\":[1,0]},{\"embedding\":[0,1]}]}";
        assertThat(service.embedAll(List.of("一", "二")).vectors()).containsExactly(new float[]{1, 0}, new float[]{0, 1});
    }
}
