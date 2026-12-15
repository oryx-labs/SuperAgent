package com.superagent.event.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.core.channel.ChannelOutboxMessage;
import com.superagent.core.channel.ChannelSendException;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.EventSourceStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.event.InboxService;
import com.superagent.event.channel.ChannelIdentityService;
import com.superagent.platform.integration.IntegrationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Slack: Events API payloads, and chat.postMessage for replies. Requests are checked with the app's signing secret
 * (HMAC over the raw body, five-minute clock window); a legacy verification token is accepted when no signing secret
 * is configured. Thread replies and rich text are the next step.
 */
@Component
public class SlackConnector extends WebChannelConnector {

    private static final Logger log = LoggerFactory.getLogger(SlackConnector.class);

    public SlackConnector(IntegrationService integrations, ChannelIdentityService identities,
                          EventSourceStore links, InboxService inbox) {
        super(EventSource.SLACK, IntegrationService.SLACK, integrations, identities, links, inbox);
    }

    @Override
    public String verify(String companyId, Map<String, String> query) {
        return null;
    }

    @Override
    public String receive(String companyId, Map<String, String> query, String body) {
        return receive(companyId, query, Map.of(), body);
    }

    @Override
    public String receive(String companyId, Map<String, String> query, Map<String, String> headers, String body) {
        return TenantContext.call(companyId, () -> {
            if (!ready()) {
                return "";
            }
            try {
                JsonNode root = JSON.readTree(body == null ? "{}" : body);
                if (!proofOk(headers, root, body)) {
                    return "";
                }
                if ("url_verification".equals(root.path("type").asText())) {
                    return root.path("challenge").asText("");
                }
                JsonNode event = root.path("event");
                if (!"message".equals(event.path("type").asText()) || !event.path("subtype").asText("").isEmpty()) {
                    return "";
                }
                String user = event.path("user").asText("");
                String text = event.path("text").asText("");
                String channel = event.path("channel").asText("");
                if (!user.isEmpty() && !text.isBlank()) {
                    deliver("slack", user, user, text, event.path("ts").asText(""), channel,
                            channel.startsWith("D") ? "p2p" : "group", body);
                }
            } catch (IOException e) {
                log.warn("slack: unreadable event: {}", e.getMessage());
            }
            return "";
        });
    }

    /**
     * The signing secret proves the request came from Slack: HMAC-SHA256 over {@code v0:timestamp:body}, with a
     * five-minute window against replay. Without a signing secret the legacy verification token must match.
     */
    private boolean proofOk(Map<String, String> headers, JsonNode root, String body) {
        String secret = config("signingSecret");
        if (secret == null) {
            String expected = config("verificationToken");
            return expected != null && expected.equals(root.path("token").asText(""));
        }
        String timestamp = header(headers, "X-Slack-Request-Timestamp");
        String signature = header(headers, "X-Slack-Signature");
        if (timestamp == null || signature == null || !fresh(timestamp)) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = "v0=" + HexFormat.of().formatHex(
                    mac.doFinal(("v0:" + timestamp + ":" + body).getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    signature.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    private static String header(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static boolean fresh(String timestamp) {
        try {
            long seconds = Long.parseLong(timestamp.strip());
            return Math.abs(Instant.now().getEpochSecond() - seconds) <= 300;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    @Override
    public void send(ChannelOutboxMessage message) throws ChannelSendException {
        if (!ready()) {
            throw failure("Slack 未配置完成");
        }
        EventSource source = linkOf(message, "slack");
        try {
            var payload = JSON.createObjectNode().put("channel", source.ownerExternalId())
                    .put("text", message.body());
            if (message.destination() != null) {
                payload.put("thread_ts", message.destination()); // answer inside the thread it came from
            }
            HttpResponse<String> r = postJson("https://slack.com/api/chat.postMessage",
                    "Bearer " + config("botToken"), payload.toString());
            if (r.statusCode() >= 300 || !JSON.readTree(bodyOf(r)).path("ok").asBoolean(false)) {
                throw new ChannelSendException("Slack 发送失败：" + bodyOf(r), true);
            }
        } catch (IOException | InterruptedException e) {
            throw failure("Slack 发送失败", e);
        }
    }
}
