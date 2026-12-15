package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.knowledge.KnowledgeAdapter;
import com.superagent.core.knowledge.KnowledgeAuthRequiredException;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.core.net.EgressGuard;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * A LightRAG server (its storage may be OpenSearch; that stays behind LightRAG), asked for the retrieved context only,
 * not a generated answer: graph entities, relations and text chunks around the query, which the agent reads as
 * material. Defaults follow LightRAG's {@code /query} endpoint; the path, the mode and the key header can be changed in
 * the base's advanced settings ({@code queryPath}, {@code mode}, {@code keyHeader}).
 */
@Component
public class LightRagAdapter implements KnowledgeAdapter {

    public static final String TYPE = "lightrag";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final int MAX_BODY = 1024 * 1024;
    private static final int SNIPPET = 4000;

    private EgressGuard egress = EgressGuard.PUBLIC_ONLY; // tests point it elsewhere

    void setEgress(EgressGuard egress) {
        this.egress = egress;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String label() {
        return "LightRAG（可用 OpenSearch 存储）";
    }

    @Override
    public Access access() {
        return Access.BASE;
    }

    @Override
    public boolean needsEndpoint() {
        return true;
    }

    @Override
    public List<KnowledgeHit> search(KnowledgeBase base, KnowledgeSearchQuery query, String credential)
            throws IOException, InterruptedException {
        JsonNode config = config(base.config());
        String url = trimSlash(base.endpoint()) + path(config.path("queryPath").asText("/query"));
        if (!url.toLowerCase(Locale.ROOT).startsWith("https://")) {
            throw new IOException("LightRAG 地址必须是 https://");
        }
        egress.check(url); // resolved and checked right before the call
        ObjectNode body = JSON.createObjectNode();
        body.put("query", query.query());
        body.put("mode", config.path("mode").asText("hybrid"));
        body.put("only_need_context", true);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT)
                .header("content-type", "application/json")
                .header("accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (credential != null) {
            request.header(config.path("keyHeader").asText("X-API-Key"), credential);
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER).build();
        HttpResponse<InputStream> response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        String text;
        try (InputStream in = response.body()) {
            text = new String(in.readNBytes(MAX_BODY), StandardCharsets.UTF_8);
        }
        if (response.statusCode() == 401 || response.statusCode() == 403) {
            throw new KnowledgeAuthRequiredException("LightRAG 拒绝了这个 Key");
        }
        if (response.statusCode() >= 300) {
            throw new IOException("LightRAG 返回 HTTP " + response.statusCode());
        }
        return hits(base, query.query(), text);
    }

    /** The context comes back as one text ({@code response}); it is one hit, the material for the agent to read. */
    static List<KnowledgeHit> hits(KnowledgeBase base, String query, String body) throws IOException {
        JsonNode node;
        try {
            node = JSON.readTree(body);
        } catch (IOException e) {
            throw new IOException("LightRAG 返回的不是 JSON");
        }
        String context = node.path("response").asText("").strip();
        if (context.isEmpty() || context.toLowerCase(Locale.ROOT).startsWith("sorry")) {
            return List.of(); // its way of saying nothing relevant was found
        }
        String snippet = context.length() <= SNIPPET ? context : context.substring(0, SNIPPET) + "…";
        return List.of(new KnowledgeHit(base.id(), base.name(), "rag_context", base.id() + ":" + query,
                "LightRAG：" + query, null, snippet, null, null, 1.0));
    }

    private static JsonNode config(String raw) {
        try {
            return raw == null || raw.isBlank() ? JSON.createObjectNode() : JSON.readTree(raw);
        } catch (IOException e) {
            return JSON.createObjectNode();
        }
    }

    private static String path(String p) {
        String clean = p == null || p.isBlank() ? "/query" : p.strip();
        if (clean.contains("://") || clean.contains("..") || clean.contains("@")) {
            throw new IllegalArgumentException("queryPath 只能是路径，例如 /query");
        }
        return clean.startsWith("/") ? clean : "/" + clean;
    }

    private static String trimSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
