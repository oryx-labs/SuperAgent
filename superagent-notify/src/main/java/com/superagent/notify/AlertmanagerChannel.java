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
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The company's Alertmanager: everything is posted to its v2 alerts API, which then converges, dedupes, escalates and
 * routes it by its own rules. A resolved notification carries {@code endsAt}, which is how Alertmanager closes it.
 * The token is the channel's headers (an {@code Authorization: Bearer …} or basic auth pair).
 */
@Component
public class AlertmanagerChannel implements NotifyChannel {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> MAP = new TypeReference<>() { };

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Override
    public ChannelType type() {
        return ChannelType.ALERTMANAGER;
    }

    @Override
    public void send(ChannelInstance channel, Notification n, String config, String target) throws Exception {
        Map<String, String> cfg = config == null || config.isBlank() ? Map.of() : JSON.readValue(config, MAP);
        URI uri = EgressGuard.PUBLIC_ONLY.check(alertsUrl(channel.target()));
        String body = JSON.writeValueAsString(List.of(alert(n)));

        HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        String headers = cfg.get("headers");
        if (headers != null && !headers.isBlank()) {
            for (Map.Entry<String, String> e : JSON.readValue(headers, MAP).entrySet()) {
                request.header(e.getKey(), e.getValue());
            }
        }
        HttpResponse<String> response = http.send(request.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException("Alertmanager 返回 HTTP " + response.statusCode() + "："
                    + brief(response.body()));
        }
    }

    /** One alert in Alertmanager's v2 shape: our labels plus the few it expects, and {@code endsAt} once resolved. */
    static Map<String, Object> alert(Notification n) {
        Map<String, String> labels = new LinkedHashMap<>(n.labels());
        labels.put("alertname", labels.getOrDefault("alertname", n.title()));
        labels.put("severity", n.severity().name().toLowerCase(Locale.ROOT));
        labels.putIfAbsent("source", n.source());
        labels.putIfAbsent("kind", n.kind().name().toLowerCase(Locale.ROOT));
        if (n.fingerprint() != null && !n.fingerprint().isBlank()) {
            labels.put("superagent_fingerprint", n.fingerprint());
        }
        Map<String, String> annotations = new LinkedHashMap<>();
        annotations.put("summary", n.title());
        if (n.body() != null && !n.body().isBlank()) {
            annotations.put("description", n.body());
        }
        Map<String, Object> alert = new LinkedHashMap<>();
        alert.put("labels", labels);
        alert.put("annotations", annotations);
        alert.put("startsAt", DateTimeFormatter.ISO_INSTANT.format(n.firstAt()));
        if (!n.firing()) {
            Instant ends = n.resolvedAt() == null ? Instant.now() : n.resolvedAt();
            alert.put("endsAt", DateTimeFormatter.ISO_INSTANT.format(ends));
        }
        if (n.link() != null && !n.link().isBlank()) {
            alert.put("generatorURL", n.link());
        }
        return alert;
    }

    /** Either the full alerts endpoint or the server's base URL, which gets the standard path appended. */
    static String alertsUrl(String target) {
        String url = target == null ? "" : target.strip();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url.endsWith("/api/v2/alerts") ? url : url + "/api/v2/alerts";
    }

    private static String brief(String body) {
        if (body == null) {
            return "";
        }
        return body.length() > 300 ? body.substring(0, 300) + "…" : body;
    }
}
