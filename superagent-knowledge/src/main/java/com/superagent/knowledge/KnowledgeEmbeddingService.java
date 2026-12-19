package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.provider.ModelRouter;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.platform.apikey.ApiKeyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The embedding model behind the built-in knowledge base's vectors: an OpenAI-compatible
 * {@code POST {base}/embeddings} call on the company's API key pool (the same endpoint and key the CLIs run on).
 * The admin only picks the model — by default the standard tier's recommended one — and vectors are on as soon as
 * both a model and a key are there; without them the built-in base is searched by text only.
 */
@Component
public class KnowledgeEmbeddingService {

    /** The system setting holding the chosen model id; absent or blank: the default (standard tier's recommended). */
    static final String SETTING = "knowledge.embedding";
    /** The tier whose recommended model is the default, as it is for the other defaults. */
    static final String DEFAULT_TIER = "standard";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** The model vectors run on. */
    public record Config(String model) {
    }

    /** The vectors and the input tokens the endpoint billed for them (0 when it doesn't say). */
    public record EmbeddingResult(List<float[]> vectors, long tokens) {
    }

    private final SystemSettingStore settings;
    private ApiKeyService keys; // optional: null in tests
    private ModelRouter models; // optional: null in tests

    public KnowledgeEmbeddingService(SystemSettingStore settings) {
        this.settings = settings;
    }

    @Autowired(required = false)
    void setKeys(ApiKeyService keys) {
        this.keys = keys;
    }

    @Autowired(required = false)
    void setModels(ModelRouter models) {
        this.models = models;
    }

    /** The admin's pick; null when none is saved (the default is used). The old JSON form is not carried over. */
    public String chosenModel() {
        String stored = settings.all().get(SETTING);
        if (stored == null) {
            return null;
        }
        String clean = stored.strip();
        if (clean.isEmpty() || clean.startsWith("{")) {
            return null;
        }
        return clean;
    }

    /** The default model: the standard tier's recommended one; null when none can run. */
    public String defaultModel() {
        return models == null ? null : models.recommendedModel(DEFAULT_TIER).orElse(null);
    }

    /** The model vectors run on: the chosen one, else the default; null when there is none. */
    public String model() {
        String chosen = chosenModel();
        return chosen != null ? chosen : defaultModel();
    }

    /** The models the admin may choose from: the ones a conversation may run on now. */
    public List<String> availableModels() {
        return models == null ? List.of() : models.chatModels();
    }

    /** Vectors are on when there is a model and an API key an embedding call could use. */
    public Optional<Config> config() {
        String model = model();
        if (model == null || keys == null || keys.openAiCredential().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Config(model));
    }

    public boolean enabled() {
        return config().isPresent();
    }

    /** Saves the chosen model; blank goes back to the default. */
    public void save(String model) {
        settings.put(SETTING, model == null || model.isBlank() ? null : model.strip());
    }

    /** One embedding. */
    public float[] embed(String text) {
        return embedAll(List.of(text)).vectors().get(0);
    }

    /** Embeddings for several texts, in the same order; one request when the endpoint allows it. */
    public EmbeddingResult embedAll(List<String> texts) {
        String model = model();
        if (model == null) {
            throw new IllegalStateException("没有可用的 embedding 模型");
        }
        if (texts.isEmpty()) {
            return new EmbeddingResult(List.of(), 0);
        }
        ApiKeyService.PoolCredential credential = keys == null ? null : keys.openAiCredential().orElse(null);
        if (credential == null) {
            throw new IllegalStateException("没有可用的 API Key");
        }
        String key = credential.credential().apiKey();
        StringBuilder body = new StringBuilder("{\"model\":").append(quote(model)).append(",\"input\":[");
        for (int i = 0; i < texts.size(); i++) {
            body.append(i == 0 ? "" : ",").append(quote(texts.get(i)));
        }
        body.append("]}");

        // The pool owns the trust decision for its endpoint (an internal gateway is allowed, link-local / metadata is not).
        URI endpoint = keys.checkEndpoint(stripSlash(credential.credential().baseUrl()) + "/embeddings");
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (key != null && !key.isBlank()) {
            request.header("Authorization", "Bearer " + key);
        }
        HttpResponse<String> response;
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT)
                    .followRedirects(HttpClient.Redirect.NEVER).build();
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException("embedding 请求失败：" + e.getMessage(), e);
        }
        if (response.statusCode() / 100 != 2) {
            // The status only: the body may echo back what was sent, and errors travel as far as the page.
            throw new IllegalStateException("embedding 接口返回 " + response.statusCode());
        }
        try {
            JsonNode root = JSON.readTree(response.body());
            JsonNode data = root.path("data");
            if (!data.isArray() || data.size() != texts.size()) {
                throw new IllegalStateException("embedding 返回的条数与请求不一致");
            }
            long tokens = root.path("usage").path("prompt_tokens").asLong(
                    root.path("usage").path("total_tokens").asLong(0));
            List<float[]> out = new ArrayList<>(texts.size());
            for (JsonNode item : data) {
                JsonNode vector = item.path("embedding");
                float[] values = new float[vector.size()];
                for (int i = 0; i < values.length; i++) {
                    values[i] = (float) vector.get(i).asDouble();
                }
                out.add(values);
            }
            return new EmbeddingResult(out, tokens);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("embedding 返回无法解析：" + e.getMessage(), e);
        }
    }

    private static String stripSlash(String url) {
        String clean = url.strip();
        return clean.endsWith("/") ? clean.substring(0, clean.length() - 1) : clean;
    }

    private static String quote(String text) {
        try {
            return JSON.writeValueAsString(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
