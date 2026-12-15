package com.superagent.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.net.EgressGuard;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A group robot: Feishu / Lark, DingTalk or WeCom's incoming webhook. The platform comes from the configuration
 * ({@code platform}) or is guessed from the URL; {@code secret} is the robot's signing secret, when it has one.
 */
@Component
public class ImBotChannel implements NotifyChannel {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> CONFIG = new TypeReference<>() { };

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Override
    public ChannelType type() {
        return ChannelType.IM_BOT;
    }

    @Override
    public void send(ChannelInstance channel, Notification n, String config, String target) throws Exception {
        Map<String, String> cfg = config == null || config.isBlank() ? Map.of() : JSON.readValue(config, CONFIG);
        String url = channel.target() == null ? "" : channel.target().strip();
        if (url.isBlank()) {
            throw new IllegalArgumentException("这个渠道没有填群机器人地址");
        }
        String platform = cfg.getOrDefault("platform", "").strip().toLowerCase(Locale.ROOT);
        if (platform.isEmpty()) {
            platform = guess(url);
        }
        String text = NotifyTemplate.text(n);
        String body;
        switch (platform) {
            case "feishu", "lark" -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("msg_type", "text");
                payload.put("content", Map.of("text", text));
                String secret = cfg.get("secret");
                if (secret != null && !secret.isBlank()) {
                    String timestamp = String.valueOf(System.currentTimeMillis() / 1000);
                    payload.put("timestamp", timestamp);
                    payload.put("sign", Hmac.base64(timestamp + "\n" + secret, ""));
                }
                body = JSON.writeValueAsString(payload);
            }
            case "dingtalk" -> {
                String secret = cfg.get("secret");
                if (secret != null && !secret.isBlank()) {
                    String timestamp = String.valueOf(System.currentTimeMillis());
                    String sign = URLEncoder.encode(Hmac.base64(secret, timestamp + "\n" + secret), StandardCharsets.UTF_8);
                    url += (url.contains("?") ? "&" : "?") + "timestamp=" + timestamp + "&sign=" + sign;
                }
                body = JSON.writeValueAsString(Map.of("msgtype", "text", "text", Map.of("content", text)));
            }
            case "wecom", "wechat" -> body = JSON.writeValueAsString(
                    Map.of("msgtype", "text", "text", Map.of("content", text)));
            default -> throw new IllegalArgumentException("不认识的群机器人类型：" + platform);
        }
        post(url, body);
    }

    private void post(String url, String body) throws Exception {
        // Same rule as the generic webhook: only public http(s) targets, so a channel cannot be pointed at the
        // server's own network or cloud metadata.
        URI uri = EgressGuard.PUBLIC_ONLY.check(url);
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException("群机器人返回 HTTP " + response.statusCode());
        }
        String answer = response.body() == null ? "" : response.body();
        // Feishu / DingTalk / WeCom answer 200 even when they refuse: the error code is in the body, not the status.
        if ((answer.contains("\"code\":") && !answer.contains("\"code\":0") && !answer.contains("\"code\": 0"))
                || (answer.contains("\"errcode\":") && !answer.contains("\"errcode\":0")
                    && !answer.contains("\"errcode\": 0"))) {
            throw new IllegalStateException("群机器人拒收，请检查地址、签名和机器人配置");
        }
    }

    private static String guess(String url) {
        String u = url.toLowerCase(Locale.ROOT);
        if (u.contains("feishu") || u.contains("larksuite")) {
            return "feishu";
        }
        if (u.contains("dingtalk")) {
            return "dingtalk";
        }
        if (u.contains("wecom") || u.contains("qyapi.weixin")) {
            return "wecom";
        }
        throw new IllegalArgumentException("请指定群机器人类型（feishu / dingtalk / wecom）");
    }

}
