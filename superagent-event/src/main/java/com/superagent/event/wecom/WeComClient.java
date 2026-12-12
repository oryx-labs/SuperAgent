package com.superagent.event.wecom;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.error.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The two calls a WeCom app needs: an access token (cached) and one application message to one employee. */
@Component
class WeComClient {

    private static final Logger log = LoggerFactory.getLogger(WeComClient.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private record Cached(String token, Instant until) {
    }

    private final String baseUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Map<String, Cached> tokens = new ConcurrentHashMap<>();

    WeComClient(@Value("${superagent.wecom.base-url:https://qyapi.weixin.qq.com}") String baseUrl) {
        this.baseUrl = baseUrl;
    }

    String token(String corpId, String secret) throws IOException, InterruptedException {
        String key = corpId + "\u0000" + secret;
        Cached cached = tokens.get(key);
        if (cached != null && Instant.now().isBefore(cached.until())) {
            return cached.token();
        }
        URI uri = URI.create(baseUrl + "/cgi-bin/gettoken?corpid=" + enc(corpId) + "&corpsecret=" + enc(secret));
        JsonNode answer = get(uri);
        String token = answer.path("access_token").asText(null);
        if (token == null || token.isBlank()) {
            throw new IOException("企业微信 gettoken 失败：" + answer.path("errmsg").asText(""));
        }
        long ttl = Math.max(60, answer.path("expires_in").asLong(7200) - 120); // refreshed before it runs out
        tokens.put(key, new Cached(token, Instant.now().plusSeconds(ttl)));
        return token;
    }

    /** One application message to one employee; a failure is logged, never thrown into the message flow. */
    void send(String corpId, String secret, String agentId, String userId, String text) {
        try {
            sendNow(corpId, secret, agentId, userId, text);
        } catch (NumberFormatException e) {
            log.warn("wecom send failed: AgentId 不是数字：{}", agentId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("wecom send failed: {}", e.getMessage());
        } catch (IOException | RuntimeException e) {
            log.warn("wecom send failed: {}", e.getMessage());
        }
    }

    /** The same message, throwing so the outbox can decide whether to retry. */
    void sendNow(String corpId, String secret, String agentId, String userId, String text)
            throws IOException, InterruptedException {
        sendNow(corpId, secret, agentId, userId, text, false);
    }

    /** {@code markdown}: the markdown form; a card is sent the same way (title as the first line). */
    void sendNow(String corpId, String secret, String agentId, String userId, String text, boolean markdown)
            throws IOException, InterruptedException {
        String token = token(corpId, secret);
        String type = markdown ? "markdown" : "text";
        String body = JSON.createObjectNode()
                .put("touser", userId)
                .put("msgtype", type)
                .put("agentid", Long.parseLong(agentId == null ? "0" : agentId.strip()))
                .set(type, JSON.createObjectNode().put("content", text))
                .toString();
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/cgi-bin/message/send?access_token=" + enc(token)))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        JsonNode answer = JSON.readTree(http.send(req, HttpResponse.BodyHandlers.ofString()).body());
        if (answer.path("errcode").asInt(0) != 0) {
            throw new IOException("企业微信发送失败：" + answer.path("errcode").asInt() + " " + answer.path("errmsg").asText());
        }
    }

    byte[] download(String corpId, String secret, String mediaId) throws IOException, InterruptedException {
        String token = token(corpId, secret);
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/cgi-bin/media/get?access_token=" + enc(token)
                        + "&media_id=" + enc(mediaId)))
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();
        HttpResponse<byte[]> response = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException("企业微信返回 HTTP " + response.statusCode());
        }
        return response.body();
    }

    /** Uploads one file as {@code image} / {@code file} / {@code voice}; returns the media id to send with. */
    String uploadMedia(String corpId, String secret, String type, String name, byte[] bytes)
            throws IOException, InterruptedException {
        String token = token(corpId, secret);
        String boundary = "----superagent" + java.util.UUID.randomUUID();
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"media\"; filename=\"" + safeName(name) + "\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(bytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/cgi-bin/media/upload?access_token=" + enc(token)
                        + "&type=" + enc(type)))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        JsonNode answer = JSON.readTree(http.send(req, HttpResponse.BodyHandlers.ofString()).body());
        String mediaId = answer.path("media_id").asText(null);
        if (mediaId == null || mediaId.isBlank()) {
            throw new IOException("企业微信上传失败：" + answer.path("errcode").asInt() + " "
                    + answer.path("errmsg").asText());
        }
        return mediaId;
    }

    /** One uploaded file as its own message: {@code image} or {@code file}. */
    void sendMediaNow(String corpId, String secret, String agentId, String userId, String msgType, String mediaId)
            throws IOException, InterruptedException {
        String token = token(corpId, secret);
        String body = JSON.createObjectNode()
                .put("touser", userId)
                .put("msgtype", msgType)
                .put("agentid", Long.parseLong(agentId == null ? "0" : agentId.strip()))
                .set(msgType, JSON.createObjectNode().put("media_id", mediaId))
                .toString();
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/cgi-bin/message/send?access_token=" + enc(token)))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        JsonNode answer = JSON.readTree(http.send(req, HttpResponse.BodyHandlers.ofString()).body());
        if (answer.path("errcode").asInt(0) != 0) {
            throw new IOException("企业微信发送失败：" + answer.path("errcode").asInt() + " " + answer.path("errmsg").asText());
        }
    }

    private static String safeName(String name) {
        return name == null || name.isBlank() ? "file" : name.replaceAll("[\"\\r\\n]", "_");
    }

    private JsonNode get(URI uri) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build();
        HttpResponse<String> response = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("企业微信返回 HTTP " + response.statusCode());
        }
        return JSON.readTree(response.body());
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
