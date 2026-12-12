package com.superagent.event.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.core.channel.ChannelOutboxMessage;
import com.superagent.core.channel.ChannelSendException;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.EventSourceStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.event.InboxService;
import com.superagent.event.channel.ChannelIdentityService;
import com.superagent.event.channel.ChannelMediaService;
import com.superagent.platform.integration.IntegrationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Map;

/**
 * WeChat official accounts (公众号): a webhook verified by the SHA-1 signature WeChat's console shows (and, in safe
 * mode, an AES-encrypted envelope), text and image messages into the inbox, and replies through the customer-service
 * message API.
 */
@Component
public class WeChatMpConnector extends WebChannelConnector {

    private static final Logger log = LoggerFactory.getLogger(WeChatMpConnector.class);

    private final String baseUrl;
    private final ChannelMediaService media;

    public WeChatMpConnector(IntegrationService integrations, ChannelIdentityService identities,
                             EventSourceStore links, InboxService inbox, ChannelMediaService media,
                             @Value("${superagent.wechat-mp.base-url:https://api.weixin.qq.com}") String baseUrl) {
        super(EventSource.WECHAT_MP, IntegrationService.WECHAT_MP, integrations, identities, links, inbox);
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.media = media;
    }

    @Override
    public String verify(String companyId, Map<String, String> query) {
        return TenantContext.call(companyId, () -> signatureMatches(query) ? query.get("echostr") : null);
    }

    @Override
    public String receive(String companyId, Map<String, String> query, String body) {
        return TenantContext.call(companyId, () -> {
            if (!ready()) {
                return "";
            }
            String xml = body == null ? "" : body;
            try {
                String encrypted = WeChatMpMessage.encrypted(xml);
                if (encrypted != null) {
                    String key = config("encodingAesKey");
                    if (key == null || !encryptedSignatureMatches(query, encrypted)) {
                        return "";
                    }
                    xml = WeChatMpMessage.decrypt(key, encrypted);
                } else if (!signatureMatches(query)) {
                    return "";
                }
            } catch (IllegalArgumentException e) {
                log.warn("wechat-mp: {}", e.getMessage());
                return "";
            }
            WeChatMpMessage m = WeChatMpMessage.parse(xml);
            if (m == null) {
                return "success";
            }
            String text = textOf(m);
            if (text != null) {
                String owner = deliver(config("appId"), m.from(), m.from(), text, m.msgId(), null, "p2p", body);
                if (owner != null) {
                    saveMedia(owner, m);
                }
            }
            return "success";
        });
    }

    /** What a message says, or its placeholder; null for a type this connector does not take yet. */
    private static String textOf(WeChatMpMessage m) {
        return switch (m.msgType()) {
            case "text" -> m.content();
            case "voice" -> m.recognition() != null && !m.recognition().isBlank() ? m.recognition() : "[语音]";
            case "image" -> "[图片]";
            case "video", "shortvideo" -> "[视频]";
            case "location" -> "[位置]";
            case "link" -> "[链接]";
            default -> null;
        };
    }

    /** The picture, voice or video behind a message: downloaded once and kept as the message's attachment. */
    private void saveMedia(String owner, WeChatMpMessage m) {
        try {
            String key;
            String name;
            String mime;
            byte[] bytes;
            switch (m.msgType()) {
                case "image" -> {
                    key = m.mediaId() != null && !m.mediaId().isBlank() ? m.mediaId() : m.picUrl();
                    name = "图片." + extension(m.format(), "jpg");
                    mime = "image/jpeg";
                    bytes = m.picUrl() != null ? getBytes(m.picUrl()) : download(m.mediaId());
                }
                case "voice" -> {
                    key = m.mediaId();
                    name = "语音." + extension(m.format(), "amr");
                    mime = audioMime(m.format());
                    bytes = download(m.mediaId());
                }
                case "video", "shortvideo" -> {
                    key = m.mediaId();
                    name = "视频.mp4";
                    mime = "video/mp4";
                    bytes = download(m.mediaId());
                }
                default -> {
                    return;
                }
            }
            if (key == null || key.isBlank() || bytes == null || bytes.length == 0) {
                return;
            }
            media.save(owner, EventSource.WECHAT_MP, m.msgId(), key, name, mime, bytes);
        } catch (IOException | InterruptedException e) {
            log.warn("wechat-mp: could not fetch media: {}", e.getMessage());
        }
    }

    /** A media download; WeChat can answer a JSON error with HTTP 200, which is not an attachment. */
    private byte[] download(String mediaId) throws IOException, InterruptedException {
        if (mediaId == null || mediaId.isBlank()) {
            return null;
        }
        String token = accessToken();
        byte[] bytes = getBytes(baseUrl + "/cgi-bin/media/get?access_token=" + enc(token)
                + "&media_id=" + enc(mediaId));
        if (bytes != null && bytes.length > 0 && bytes[0] == '{') {
            log.warn("wechat-mp: media {} unavailable: {}", mediaId,
                    new String(bytes, StandardCharsets.UTF_8));
            return null;
        }
        return bytes;
    }

    private static String extension(String format, String fallback) {
        return format == null || format.isBlank() ? fallback : format.strip().toLowerCase();
    }

    private static String audioMime(String format) {
        String f = extension(format, "amr");
        return switch (f) {
            case "speex" -> "audio/speex";
            case "silk" -> "audio/silk";
            case "mp3" -> "audio/mpeg";
            case "wav" -> "audio/wav";
            default -> "audio/amr";
        };
    }

    @Override
    public void send(ChannelOutboxMessage message) throws ChannelSendException {
        if (!ready()) {
            throw failure("微信公众号未配置完成");
        }
        EventSource source = linkOf(message, config("appId"));
        try {
            String token = accessToken();
            String payload = JSON.createObjectNode().put("touser", source.ownerExternalId())
                    .put("msgtype", "text")
                    .set("text", JSON.createObjectNode().put("content", message.body())).toString();
            HttpResponse<String> r = postJson(
                    baseUrl + "/cgi-bin/message/custom/send?access_token=" + enc(token), null, payload);
            JsonNode answer = JSON.readTree(bodyOf(r));
            if (r.statusCode() >= 300 || answer.path("errcode").asInt(0) != 0) {
                throw new ChannelSendException("微信公众号发送失败："
                        + answer.path("errmsg").asText("HTTP " + r.statusCode()), true);
            }
        } catch (IOException | InterruptedException e) {
            throw failure("微信公众号发送失败", e);
        }
    }

    private String accessToken() throws IOException, InterruptedException {
        String url = baseUrl + "/cgi-bin/token?grant_type=client_credential&appid=" + enc(config("appId"))
                + "&secret=" + enc(config("appSecret"));
        JsonNode answer = JSON.readTree(bodyOf(get(url)));
        String token = answer.path("access_token").asText(null);
        if (token == null) {
            throw new IOException("微信公众号没有返回 access_token：" + answer.path("errmsg").asText(""));
        }
        return token;
    }

    private boolean signatureMatches(Map<String, String> query) {
        String token = config("token");
        String signature = query.get("signature");
        String expected = signature(token, query.get("timestamp"), query.get("nonce"));
        return token != null && signature != null && expected != null && signature.equalsIgnoreCase(expected);
    }

    /** Safe mode signs the encrypted payload too: sha1 over token, timestamp, nonce and Encrypt, sorted. */
    private boolean encryptedSignatureMatches(Map<String, String> query, String encrypted) {
        String token = config("token");
        String signature = query.get("msg_signature");
        String expected = signature(token, query.get("timestamp"), query.get("nonce"), encrypted);
        return token != null && signature != null && expected != null && signature.equalsIgnoreCase(expected);
    }

    /** WeChat's URL check: sort token, timestamp and nonce, join, SHA-1, hex. */
    static String signature(String token, String timestamp, String nonce) {
        return signature(token, timestamp, nonce, null);
    }

    static String signature(String token, String timestamp, String nonce, String extra) {
        if (token == null || timestamp == null || nonce == null) {
            return null;
        }
        String[] parts = extra == null ? new String[]{token, timestamp, nonce}
                : new String[]{token, timestamp, nonce, extra};
        Arrays.sort(parts);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1")
                    .digest(String.join("", parts).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is required", e);
        }
    }
}
