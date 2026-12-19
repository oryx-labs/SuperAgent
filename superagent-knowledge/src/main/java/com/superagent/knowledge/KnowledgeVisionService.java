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
import java.util.Base64;
import java.util.Optional;

/**
 * The company's vision model, for the text of scanned pages and images: an OpenAI-compatible
 * {@code POST {url}/chat/completions} endpoint that takes an image, configured per company in system settings (url,
 * model and an encrypted key). Without it images and scans are indexed by their names only; with it they are read
 * (or, when they carry no text, described) once, when indexed. Paid per call by the company.
 */
@Component
public class KnowledgeVisionService {

    /** The system setting holding the JSON configuration; one per company. */
    static final String SETTING = "knowledge.vision";

    static final String PROMPT = "请提取这张图片中的全部文字，按阅读顺序输出，段落之间换行，表格用制表符分列。"
            + "如果图片里没有文字，或者是一张照片、截图、图表，就用一两句简单的话描述它的内容，方便以后搜索。不要编造，不要解释你在做什么。";
    /** One image sent to the model: larger ones are left to be indexed by name only. */
    static final int MAX_IMAGE_BYTES = 4 * 1024 * 1024;

    private static final Logger log = LoggerFactory.getLogger(KnowledgeVisionService.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(90);

    /** What the page may see: never the key. */
    public record Config(String url, String model) {
    }

    /** The model's answer and the tokens it billed, 0 when the endpoint does not say. */
    public record Result(String model, String text, long inputTokens, long outputTokens) {
    }

    private final SystemSettingStore settings;
    private final SecretCipher cipher;
    /** Only public endpoints: an admin-configurable address the server calls mustn't become a way into the network. */
    private EgressGuard egress = EgressGuard.PUBLIC_ONLY;

    public KnowledgeVisionService(SystemSettingStore settings, SecretCipher cipher) {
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
        if (url.isBlank() || model.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new Config(url.strip(), model.strip()));
    }

    public boolean enabled() {
        return config().isPresent();
    }

    /** Saves the configuration. A blank key keeps the saved one; a blank url or model clears it and turns vision off. */
    public void save(String url, String model, String key) {
        if (url == null || url.isBlank() || model == null || model.isBlank()) {
            settings.put(SETTING, null);
            return;
        }
        String nextUrl = stripSlash(url);
        egress.check(nextUrl);
        // The key goes wherever the address points: a new address needs the key typed again, or anyone who can edit
        // the setting could point it at their own server and collect the stored key.
        if (!nextUrl.equals(savedUrl()) && (key == null || key.isBlank()) && savedKey() != null) {
            throw new IllegalArgumentException("修改接口地址时需要重新填写 API Key");
        }
        String savedKey = key == null || key.isBlank() ? savedKey() : cipher.encrypt(key.strip());
        try {
            ObjectNode out = JSON.createObjectNode().put("url", nextUrl).put("model", model.strip())
                    .put("key", savedKey == null ? "" : savedKey);
            settings.put(SETTING, JSON.writeValueAsString(out));
        } catch (Exception e) {
            throw new IllegalStateException("cannot save the vision configuration", e);
        }
    }

    /** Reads one image: the text on it, or a short description when it has none. */
    public Result describe(byte[] image, String mimeType) {
        Config config = config().orElseThrow(() -> new IllegalStateException("没有配置视觉模型"));
        if (image == null || image.length == 0) {
            throw new IllegalArgumentException("图片是空的");
        }
        if (image.length > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException(String.format(java.util.Locale.ROOT,
                    "图片有 %.1f MB，超过视觉解析的上限 %d MB", image.length / 1048576.0, MAX_IMAGE_BYTES / 1048576));
        }
        String dataUrl = "data:" + mimeType + ";base64," + Base64.getEncoder().encodeToString(image);
        ObjectNode body = JSON.createObjectNode().put("model", config.model()).put("max_tokens", 2048);
        ObjectNode message = body.putArray("messages").addObject().put("role", "user");
        var content = message.putArray("content");
        content.addObject().put("type", "text").put("text", PROMPT);
        content.addObject().put("type", "image_url").putObject("image_url").put("url", dataUrl);

        URI endpoint = URI.create(egress.check(stripSlash(config.url())).toString() + "/chat/completions");
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        String key = decryptKey();
        if (key != null && !key.isBlank()) {
            request.header("Authorization", "Bearer " + key);
        }
        HttpResponse<String> response;
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT)
                    .followRedirects(HttpClient.Redirect.NEVER).build();
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException("视觉模型请求失败：" + e.getMessage(), e);
        }
        if (response.statusCode() / 100 != 2) {
            // The status only: the body may echo back what was sent, and errors travel as far as the page.
            throw new IllegalStateException("视觉模型接口返回 " + response.statusCode());
        }
        try {
            JsonNode root = JSON.readTree(response.body());
            String text = answer(root.path("choices").path(0).path("message").path("content"));
            JsonNode usage = root.path("usage");
            long input = usage.path("prompt_tokens").asLong(0);
            long output = usage.path("completion_tokens").asLong(0);
            if (input == 0 && output == 0) {
                input = usage.path("total_tokens").asLong(0);
            }
            return new Result(config.model(), text, input, output);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("视觉模型返回无法解析：" + e.getMessage(), e);
        }
    }

    /** The message content as text: a string, or the text parts of an array. */
    private static String answer(JsonNode content) {
        if (content.isTextual()) {
            return content.asText().strip();
        }
        StringBuilder out = new StringBuilder();
        if (content.isArray()) {
            content.forEach(part -> {
                if (part.has("text")) {
                    out.append(part.path("text").asText()).append('\n');
                }
            });
        }
        return out.toString().strip();
    }

    private JsonNode raw() {
        String stored = settings.all().get(SETTING);
        if (stored == null || stored.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(stored);
        } catch (Exception e) {
            log.warn("knowledge vision setting is not valid JSON, vision stays off: {}", e.getMessage());
            return null;
        }
    }

    private String savedUrl() {
        JsonNode node = raw();
        return node == null ? "" : stripSlash(node.path("url").asText(""));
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
            log.warn("the saved vision key cannot be decrypted, sending without it: {}", e.getMessage());
            return null;
        }
    }

    private static String stripSlash(String url) {
        String clean = url.strip();
        return clean.endsWith("/") ? clean.substring(0, clean.length() - 1) : clean;
    }
}
