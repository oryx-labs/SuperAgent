package com.superagent.event.channel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.inbox.EventSource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Group robots: a chat's configured webhook for DingTalk or WeCom. The message goes to the group, not to a person,
 * so this is for announcements rather than an employee's inbox.
 */
@Service
public class ChannelRobotService {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ChannelChatBindingService bindings;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public ChannelRobotService(ChannelChatBindingService bindings) {
        this.bindings = bindings;
    }

    public void send(String channel, String chatId, String text, boolean markdown)
            throws IOException, InterruptedException {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("消息内容要填");
        }
        String webhook = bindings.robotWebhook(channel, chatId);
        if (webhook == null || webhook.isBlank()) {
            throw new IllegalArgumentException("这个群还没有配置机器人 Webhook");
        }
        String payload;
        if (EventSource.DINGTALK.equals(channel)) {
            ObjectNode body = JSON.createObjectNode();
            if (markdown) {
                body.put("msgtype", "markdown");
                body.set("markdown", JSON.createObjectNode().put("title", firstLine(text)).put("text", text));
            } else {
                body.put("msgtype", "text");
                body.set("text", JSON.createObjectNode().put("content", text));
            }
            payload = body.toString();
        } else if (EventSource.WECOM.equals(channel)) {
            payload = JSON.createObjectNode().put("msgtype", "text")
                    .set("text", JSON.createObjectNode().put("content", text)).toString();
        } else {
            throw new IllegalArgumentException("只有钉钉和企业微信支持群机器人 Webhook");
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(webhook)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() >= 300) {
            throw new IOException("群机器人返回 HTTP " + response.statusCode());
        }
        JsonNode answer = JSON.readTree(response.body() == null ? "{}" : response.body());
        if (answer.has("errcode") && answer.path("errcode").asInt(0) != 0) {
            throw new IOException("群机器人发送失败：" + answer.path("errmsg").asText());
        }
    }

    private static String firstLine(String text) {
        int end = text.indexOf('\n');
        return end < 0 ? text : text.substring(0, end);
    }
}
