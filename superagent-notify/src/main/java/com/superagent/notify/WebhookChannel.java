package com.superagent.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.net.EgressGuard;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A generic HTTP endpoint: JSON body, configured headers, optional HMAC-SHA256 signature over the body. The URL must
 * pass {@link EgressGuard#PUBLIC_ONLY}, so an administrator cannot point it at the server's own network.
 */
@Component
public class WebhookChannel implements NotifyChannel {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> MAP = new TypeReference<>() { };

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Override
    public ChannelType type() {
        return ChannelType.WEBHOOK;
    }

    @Override
    public void send(ChannelInstance channel, Notification n, String config, String target) throws Exception {
        send(channel, n, config, target, null);
    }

    @Override
    public void send(ChannelInstance channel, Notification n, String config, String target, DeliveryContext context)
            throws Exception {
        Map<String, String> cfg = config == null || config.isBlank() ? Map.of() : JSON.readValue(config, MAP);
        URI uri = EgressGuard.PUBLIC_ONLY.check(channel.target());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", n.id());
        payload.put("kind", n.kind().name().toLowerCase());
        payload.put("source", n.source());
        payload.put("severity", n.severity().name().toLowerCase());
        payload.put("status", n.status().name().toLowerCase());
        payload.put("title", n.title());
        payload.put("body", n.body());
        payload.put("url", n.link());
        payload.put("labels", n.labels());
        payload.put("count", n.count());
        payload.put("firstAt", n.firstAt());
        payload.put("lastAt", n.lastAt());
        if (context != null && !context.deliveryIds().isEmpty()) {
            payload.put("ackIds", context.deliveryIds());
            payload.put("ackPath", "/api/v1/notifications/ack/" + context.companyId() + "/");
            payload.put("ackUrl", context.ackPath(context.deliveryIds().get(0)));
        }
        String body = JSON.writeValueAsString(payload);

        HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        String headers = cfg.get("headers");
        if (headers != null && !headers.isBlank()) {
            for (Map.Entry<String, String> e : JSON.readValue(headers, MAP).entrySet()) {
                request.header(e.getKey(), e.getValue());
            }
        }
        String secret = cfg.get("secret");
        if (secret != null && !secret.isBlank()) {
            request.header("X-SuperAgent-Signature", "sha256=" + Hmac.hex(secret, body));
            request.header("X-SuperAgent-Timestamp", String.valueOf(System.currentTimeMillis()));
        }
        HttpResponse<String> response = http.send(request.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException("Webhook 返回 HTTP " + response.statusCode() + "：" + brief(response.body()));
        }
    }

    private static String brief(String body) {
        if (body == null) {
            return "";
        }
        return body.length() > 300 ? body.substring(0, 300) + "…" : body;
    }
}
