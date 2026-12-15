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
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.bouncycastle.util.encoders.Hex;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * QQ's official bot platform: webhook events and the v2 message API. The bot secret seeds the Ed25519 key pair:
 * event pushes are verified against {@code X-Signature-Ed25519} over timestamp + body, and the webhook challenge
 * (op 13) is answered by signing {@code event_ts + plain_token}.
 */
@Component
public class QqBotConnector extends WebChannelConnector {

    private static final Logger log = LoggerFactory.getLogger(QqBotConnector.class);

    public QqBotConnector(IntegrationService integrations, ChannelIdentityService identities,
                          EventSourceStore links, InboxService inbox) {
        super(EventSource.QQ_BOT, IntegrationService.QQ_BOT, integrations, identities, links, inbox);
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
                if (root.path("op").asInt(0) == 13) {
                    JsonNode d = root.path("d");
                    String plainToken = d.path("plain_token").asText("");
                    String eventTs = d.path("event_ts").asText("");
                    // Constrain the signed message: a challenge may never be shaped like a signed event body,
                    // or this would be a signing oracle for forged pushes.
                    if (!challengeOk(eventTs, plainToken)
                            || header(headers, "X-Signature-Ed25519") != null) {
                        return "";
                    }
                    return JSON.createObjectNode().put("plain_token", plainToken)
                            .put("signature", sign(eventTs + plainToken)).toString();
                }
                if (!signatureOk(headers, body)) {
                    return "";
                }
                if (!root.path("t").asText("").endsWith("MESSAGE_CREATE")) {
                    return "";
                }
                JsonNode d = root.path("d");
                String user = d.path("author").path("id").asText("");
                String text = d.path("content").asText("");
                if (!user.isEmpty() && !text.isBlank()) {
                    String channel = d.path("channel_id").asText(d.path("group_openid").asText(null));
                    deliver(config("appId"), user, d.path("author").path("username").asText(user), text,
                            d.path("id").asText(""), channel, "group", body);
                }
            } catch (IOException e) {
                log.warn("qq bot: unreadable event: {}", e.getMessage());
            }
            return "";
        });
    }

    /** The challenge may never be shaped like a signed event body (JSON), or signing it would be an oracle. */
    static boolean challengeOk(String eventTs, String plainToken) {
        return eventTs != null && eventTs.matches("[0-9]{1,20}")
                && plainToken != null && plainToken.matches("[A-Za-z0-9_-]{1,128}");
    }

    /** QQ signs every push over the timestamp header and the raw body with the key pair seeded by BotSecret. */
    private boolean signatureOk(Map<String, String> headers, String body) {
        return signatureOk(config("secret"), headers, body);
    }

    static boolean signatureOk(String secret, Map<String, String> headers, String body) {
        String timestamp = header(headers, "X-Signature-Timestamp");
        String signature = header(headers, "X-Signature-Ed25519");
        if (secret == null || timestamp == null || signature == null) {
            return false;
        }
        try {
            Ed25519Signer verifier = new Ed25519Signer();
            verifier.init(false, key(secret).generatePublicKey());
            byte[] signed = (timestamp + (body == null ? "" : body)).getBytes(StandardCharsets.UTF_8);
            verifier.update(signed, 0, signed.length);
            return verifier.verifySignature(Hex.decode(signature));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private String sign(String message) {
        return sign(config("secret"), message);
    }

    static String sign(String secret, String message) {
        Ed25519Signer signer = new Ed25519Signer();
        signer.init(true, key(secret));
        byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
        signer.update(bytes, 0, bytes.length);
        return Hex.toHexString(signer.generateSignature());
    }

    /** BotSecret is the Ed25519 seed itself, so it must be 32 bytes. */
    private static Ed25519PrivateKeyParameters key(String secret) {
        byte[] seed = secret.getBytes(StandardCharsets.UTF_8);
        if (seed.length != 32) {
            throw new IllegalArgumentException("QQ BotSecret 需为 32 字节");
        }
        return new Ed25519PrivateKeyParameters(seed, 0);
    }

    private static String header(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    @Override
    public void send(ChannelOutboxMessage message) throws ChannelSendException {
        if (!ready()) {
            throw failure("QQ 机器人未配置完成");
        }
        EventSource source = linkOf(message, config("appId"));
        try {
            var payload = JSON.createObjectNode().put("content", message.body()).put("msg_type", 0);
            if (message.destination() != null) {
                payload.put("msg_id", message.destination()); // reply to the message it answers
            }
            HttpResponse<String> r = postJson("https://api.sgroup.qq.com/v2/users/"
                            + enc(source.ownerExternalId()) + "/messages",
                    "Bot " + config("token"), payload.toString());
            if (r.statusCode() >= 300) {
                throw new ChannelSendException("QQ 机器人发送失败：HTTP " + r.statusCode() + " " + bodyOf(r), true);
            }
        } catch (IOException | InterruptedException e) {
            throw failure("QQ 机器人发送失败", e);
        }
    }
}
