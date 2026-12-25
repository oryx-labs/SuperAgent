package com.superagent.platform.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.chat.RunCredential;
import com.superagent.core.provider.ProviderCatalog;
import com.superagent.core.usage.TokenUsage;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * One question straight to a model's API, for the system's small decisions: a CLI run would carry its whole
 * system prompt and tool list (some 20K tokens) for a short answer. Only on a key of the company's own; a
 * subscription login, or a CLI with no plain API (CodeBuddy, MiniMax, Qoder), still goes through the CLI.
 */
final class ModelApi {

    record Answer(String text, TokenUsage usage) {}

    /** Long enough for a requirement's description or a memory summary; the questions asked here are short. */
    private static final int MAX_OUTPUT = 8192;

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(15)).build();

    /** Whether {@link #ask} can reach this CLI's models on {@code credential}. */
    static boolean reaches(String providerKey, RunCredential credential) {
        if (credential == null || credential.apiKey() == null || credential.apiKey().isBlank()) {
            return false;
        }
        return switch (providerKey) {
            case "claude", "codex", "gemini", "deepseek", "glm", "kimi", "qwen", "grok" -> true;
            default -> false;
        };
    }

    Answer ask(String providerKey, String model, String prompt, RunCredential credential, long timeoutSeconds)
            throws IOException, InterruptedException {
        Duration timeout = Duration.ofSeconds(Math.max(5, timeoutSeconds));
        if ("claude".equals(providerKey)) {
            return anthropic(ApiAccess.anthropic(credential).orElseThrow(), model, prompt, timeout);
        }
        if ("gemini".equals(providerKey)) {
            return gemini(credential, model, prompt, timeout);
        }
        ProviderCatalog.Entry entry = ProviderCatalog.find(providerKey).orElseThrow();
        ApiAccess access = ApiAccess.of(entry, credential).orElseThrow();
        if ("codex".equals(providerKey)) {
            return responses(access, model, prompt, timeout);
        }
        return ProviderCatalog.ANTHROPIC.equals(entry.access().protocol())
                ? anthropic(access, model, prompt, timeout) : chat(access, model, prompt, timeout);
    }

    /**
     * The same question through the model gateway: the request goes to the gateway's Anthropic / OpenAI entry with the
     * run token where a key would go; the gateway puts the company's key in and forwards it to the vendor. Gemini is
     * not proxied by the gateway (its API isn't an Anthropic / OpenAI path).
     */
    Answer askViaGateway(String gatewayBaseUrl, String token, String providerKey, String model, String prompt,
                         long timeoutSeconds) throws IOException, InterruptedException {
        Duration timeout = Duration.ofSeconds(Math.max(5, timeoutSeconds));
        String base = gatewayBaseUrl.endsWith("/")
                ? gatewayBaseUrl.substring(0, gatewayBaseUrl.length() - 1) : gatewayBaseUrl;
        if ("claude".equals(providerKey)) {
            return anthropicAt(base, token, model, prompt, timeout);
        }
        if ("gemini".equals(providerKey)) {
            return geminiAt(base, token, model, prompt, timeout);
        }
        ProviderCatalog.Entry entry = ProviderCatalog.find(providerKey).orElseThrow();
        if (ProviderCatalog.ANTHROPIC.equals(entry.access().protocol())) {
            return anthropicAt(base, token, model, prompt, timeout);
        }
        if ("codex".equals(providerKey)) {
            return responsesAt(base, token, model, prompt, timeout);
        }
        return chatAt(base, token, model, prompt, timeout);
    }

    private Answer anthropic(ApiAccess access, String model, String prompt, Duration timeout) throws IOException, InterruptedException {
        HttpRequest.Builder req = anthropicRequest(access.base(), model, prompt, timeout);
        access.authorize(req);
        return anthropicAnswer(model, send(access.base(), req));
    }

    private Answer anthropicAt(String gatewayBase, String token, String model, String prompt, Duration timeout)
            throws IOException, InterruptedException {
        HttpRequest.Builder req = anthropicRequest(gatewayBase, model, prompt, timeout).header("x-api-key", token);
        return anthropicAnswer(model, send(gatewayBase, req));
    }

    private HttpRequest.Builder anthropicRequest(String base, String model, String prompt, Duration timeout)
            throws IOException {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", MAX_OUTPUT);
        body.putArray("messages").addObject().put("role", "user").put("content", prompt);
        return post(base + "/v1/messages", body, timeout).header("anthropic-version", "2023-06-01");
    }

    private Answer anthropicAnswer(String model, JsonNode root) {
        StringBuilder text = new StringBuilder();
        root.path("content").forEach(c -> {
            if ("text".equals(c.path("type").asText())) {
                text.append(c.path("text").asText());
            }
        });
        JsonNode u = root.path("usage");
        return new Answer(text.toString(), new TokenUsage(model, u.path("input_tokens").asLong(0),
                u.path("cache_read_input_tokens").asLong(0), u.path("cache_creation_input_tokens").asLong(0), 0,
                u.path("output_tokens").asLong(0), 0, null));
    }

    private Answer chat(ApiAccess access, String model, String prompt, Duration timeout) throws IOException, InterruptedException {
        HttpRequest.Builder req = post(access.base() + "/chat/completions", chatBody(model, prompt), timeout);
        return chatAnswer(model, send(access.base(), access.authorizeBearer(req)));
    }

    private Answer chatAt(String gatewayBase, String token, String model, String prompt, Duration timeout)
            throws IOException, InterruptedException {
        HttpRequest.Builder req = post(gatewayBase + "/chat/completions", chatBody(model, prompt), timeout)
                .header("Authorization", "Bearer " + token);
        return chatAnswer(model, send(gatewayBase, req));
    }

    private ObjectNode chatBody(String model, String prompt) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", model);
        body.putArray("messages").addObject().put("role", "user").put("content", prompt);
        return body;
    }

    private Answer chatAnswer(String model, JsonNode root) {
        JsonNode u = root.path("usage");
        long cached = u.path("prompt_tokens_details").path("cached_tokens").asLong(0);
        return new Answer(root.path("choices").path(0).path("message").path("content").asText(""),
                new TokenUsage(model, Math.max(0, u.path("prompt_tokens").asLong(0) - cached), cached, 0, 0,
                        u.path("completion_tokens").asLong(0),
                        u.path("completion_tokens_details").path("reasoning_tokens").asLong(0), null));
    }

    private Answer responses(ApiAccess access, String model, String prompt, Duration timeout) throws IOException, InterruptedException {
        HttpRequest.Builder req = post(access.base() + "/responses", responsesBody(model, prompt), timeout);
        return responsesAnswer(model, send(access.base(), access.authorizeBearer(req)));
    }

    private Answer responsesAt(String gatewayBase, String token, String model, String prompt, Duration timeout)
            throws IOException, InterruptedException {
        HttpRequest.Builder req = post(gatewayBase + "/responses", responsesBody(model, prompt), timeout)
                .header("Authorization", "Bearer " + token);
        return responsesAnswer(model, send(gatewayBase, req));
    }

    private ObjectNode responsesBody(String model, String prompt) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", model);
        body.put("input", prompt);
        return body;
    }

    private Answer responsesAnswer(String model, JsonNode root) {
        StringBuilder text = new StringBuilder();
        root.path("output").forEach(o -> o.path("content").forEach(c -> {
            if ("output_text".equals(c.path("type").asText())) {
                text.append(c.path("text").asText());
            }
        }));
        JsonNode u = root.path("usage");
        long cached = u.path("input_tokens_details").path("cached_tokens").asLong(0);
        return new Answer(text.toString(), new TokenUsage(model, Math.max(0, u.path("input_tokens").asLong(0) - cached),
                cached, 0, 0, u.path("output_tokens").asLong(0),
                u.path("output_tokens_details").path("reasoning_tokens").asLong(0), null));
    }

    private Answer geminiAt(String gatewayBase, String token, String model, String prompt, Duration timeout)
            throws IOException, InterruptedException {
        String id = model.startsWith("models/") ? model.substring("models/".length()) : model;
        ObjectNode body = mapper.createObjectNode();
        body.putArray("contents").addObject().putArray("parts").addObject().put("text", prompt);
        JsonNode root = send(gatewayBase, post(gatewayBase + "/v1beta/models/"
                + java.net.URLEncoder.encode(id, StandardCharsets.UTF_8) + ":generateContent", body, timeout)
                .header("x-goog-api-key", token));
        return geminiAnswer(model, root);
    }

    private Answer gemini(RunCredential credential, String model, String prompt, Duration timeout) throws IOException, InterruptedException {
        String base = credential.baseUrl() == null || credential.baseUrl().isBlank() ? ProviderInferenceProbe.GEMINI_API
                : credential.baseUrl().strip().replaceAll("/+$", "");
        String id = model.startsWith("models/") ? model.substring("models/".length()) : model;
        ObjectNode body = mapper.createObjectNode();
        body.putArray("contents").addObject().putArray("parts").addObject().put("text", prompt);
        JsonNode root = send(base, post(base + "/v1beta/models/" + java.net.URLEncoder.encode(id, StandardCharsets.UTF_8)
                + ":generateContent", body, timeout).header("x-goog-api-key", credential.apiKey()));
        return geminiAnswer(model, root);
    }

    private static Answer geminiAnswer(String model, JsonNode root) {
        StringBuilder text = new StringBuilder();
        root.path("candidates").path(0).path("content").path("parts").forEach(p -> {
            if (!p.path("thought").asBoolean(false)) {
                text.append(p.path("text").asText(""));
            }
        });
        JsonNode u = root.path("usageMetadata");
        long cached = u.path("cachedContentTokenCount").asLong(0);
        return new Answer(text.toString(), new TokenUsage(model, Math.max(0, u.path("promptTokenCount").asLong(0) - cached),
                cached, 0, 0, u.path("candidatesTokenCount").asLong(0), u.path("thoughtsTokenCount").asLong(0), null));
    }

    private HttpRequest.Builder post(String url, ObjectNode body, Duration timeout) throws IOException {
        return HttpRequest.newBuilder(URI.create(url)).timeout(timeout).header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
    }

    private JsonNode send(String base, HttpRequest.Builder req) throws IOException, InterruptedException {
        HttpResponse<String> resp;
        try {
            resp = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        } catch (java.net.http.HttpTimeoutException e) {
            throw new IOException("no answer from " + base + " in time", e);
        }
        if (resp.statusCode() != 200) {
            throw new IOException(ProviderInferenceProbe.cause(resp.statusCode(), resp.body()) + "（HTTP "
                    + resp.statusCode() + ProviderInferenceProbe.errorDetail(resp.body()) + "）");
        }
        return mapper.readTree(resp.body());
    }
}
