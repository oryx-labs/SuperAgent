package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.net.EgressGuard;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.settings.SystemSettingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * The company's embedding model, for the built-in knowledge base's vectors: an OpenAI-compatible
 * {@code POST {url}/embeddings} endpoint, configured per company in system settings (url, model, dimension and an
 * encrypted key). Without it the built-in base is searched by text only; with it, search combines both.
 */
@Component
public class KnowledgeEmbeddingService {

    /** The system setting holding the JSON configuration; one per company. */
    static final String SETTING = "knowledge.embedding";

    private static final Logger log = LoggerFactory.getLogger(KnowledgeEmbeddingService.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final int MAX_BODY = 8 * 1024 * 1024;

    /** What the page may see: never the key. */
    public record Config(String url, String model, int dim) {
    }

    /** The vectors and the input tokens the endpoint billed for them (0 when it doesn't say). */
    public record EmbeddingResult(List<float[]> vectors, long tokens) {
    }

    private final SystemSettingStore settings;
    private final SecretCipher cipher;
    /** Only public endpoints: an admin-configurable address the server calls mustn't become a way into the network. */
    private EgressGuard egress = EgressGuard.PUBLIC_ONLY;

    public KnowledgeEmbeddingService(SystemSettingStore settings, SecretCipher cipher) {
        this.settings = settings;
        this.cipher = cipher;
    }

    /** Tests point this at a local server; production keeps {@link EgressGuard#PUBLIC_ONLY}. */
    void setEgress(EgressGuard egress) {
        this.egress = egress;
    }

    public Optional<Config> config() {
        JsonNode node = raw();
        if (node == null) {
            return Optional.empty();
        }
        String url = node.path("url").asText("");
        String model = node.path("model").asText("");
        int dim = node.path("dim").asInt(0);
        if (url.isBlank() || model.isBlank() || dim <= 0) {
            return Optional.empty();
        }
        return Optional.of(new Config(url.strip(), model.strip(), dim));
    }

    public boolean enabled() {
        return config().isPresent();
    }

    /**
     * Saves the configuration. A blank key keeps the saved one (so the page can show the model without the secret); a
     * blank url, model or a dimension of zero clears the whole setting and turns vectors off.
     */
    public void save(String url, String model, Integer dim, String key) {
        if (url == null || url.isBlank() || model == null || model.isBlank() || dim == null || dim <= 0) {
            settings.put(SETTING, null);
            return;
        }
        egress.check(url.strip()); // refused here, not on the first indexing run
        String savedKey = key == null || key.isBlank() ? savedKey() : cipher.encrypt(key.strip());
        try {
            ObjectNode out = JSON.createObjectNode().put("url", stripSlash(url)).put("model", model.strip())
                    .put("dim", dim).put("key", savedKey == null ? "" : savedKey);
            settings.put(SETTING, JSON.writeValueAsString(out));
        } catch (Exception e) {
            throw new IllegalStateException("cannot save the embedding configuration", e);
        }
    }

    /** One embedding. */
    public float[] embed(String text) {
        return embedAll(List.of(text)).vectors().get(0);
    }

    /** Embeddings for several texts, in the same order; one request when the endpoint allows it. */
    public EmbeddingResult embedAll(List<String> texts) {
        Config config = config().orElseThrow(() -> new IllegalStateException("没有配置 embedding 模型"));
        if (texts.isEmpty()) {
            return new EmbeddingResult(List.of(), 0);
        }
        String key = decryptKey();
        StringBuilder body = new StringBuilder("{\"model\":").append(quote(config.model())).append(",\"input\":[");
        for (int i = 0; i < texts.size(); i++) {
            body.append(i == 0 ? "" : ",").append(quote(texts.get(i)));
        }
        body.append("]}");

        URI endpoint = URI.create(egress.check(stripSlash(config.url())).toString() + "/embeddings");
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
            JsonNode data = JSON.readTree(response.body()).path("data");
            if (!data.isArray() || data.size() != texts.size()) {
                throw new IllegalStateException("embedding 返回的条数与请求不一致");
            }
            long tokens = JSON.readTree(response.body()).path("usage").path("prompt_tokens").asLong(
                    JSON.readTree(response.body()).path("usage").path("total_tokens").asLong(0));
            List<float[]> out = new ArrayList<>(texts.size());
            for (JsonNode item : data) {
                JsonNode vector = item.path("embedding");
                if (vector.size() != config.dim()) {
                    throw new IllegalStateException("embedding 维度是 " + vector.size() + "，配置的是 " + config.dim());
                }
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

    private JsonNode raw() {
        String stored = settings.all().get(SETTING);
        if (stored == null || stored.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(stored);
        } catch (Exception e) {
            log.warn("knowledge embedding setting is not valid JSON, vectors stay off: {}", e.getMessage());
            return null;
        }
    }

    private String savedKey() {
        JsonNode node = raw();
        String stored = node == null ? "" : node.path("key").asText("");
        return stored.isBlank() ? null : stored;
    }

    private String decryptKey() {
        String stored = savedKey();
        if (stored == null) {
            return null;
        }
        try {
            return cipher.decrypt(stored);
        } catch (RuntimeException e) {
            log.warn("the saved embedding key cannot be decrypted, sending without it: {}", e.getMessage());
            return null;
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
