package com.superagent.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.connector.McpServerSpec;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import com.superagent.platform.connector.ConnectorService;
import com.superagent.runtime.mcp.McpClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;

/**
 * Calls a tool on an MCP server the company already runs, using the company-level credential. Configuration:
 * the connector's id, the tool's name, and optionally its arguments as JSON. Without arguments the notification's
 * fields are sent as they are; with them, {@code ${title}}, {@code ${body}}, {@code ${severity}}, {@code ${source}},
 * {@code ${status}}, {@code ${url}}, {@code ${count}} and {@code ${id}} are replaced in string values.
 */
@Component
public class McpToolChannel implements NotifyChannel {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> CONFIG = new TypeReference<>() { };

    private final ConnectorService connectors;
    private final McpClient mcp;

    public McpToolChannel(ConnectorService connectors, McpClient mcp) {
        this.connectors = connectors;
        this.mcp = mcp;
    }

    @Override
    public ChannelType type() {
        return ChannelType.MCP_TOOL;
    }

    @Override
    public void send(ChannelInstance channel, Notification n, String config, String target) throws Exception {
        Map<String, String> cfg = config == null || config.isBlank() ? Map.of() : JSON.readValue(config, CONFIG);
        String connector = cfg.get("connector");
        String tool = cfg.get("tool");
        if (connector == null || connector.isBlank() || tool == null || tool.isBlank()) {
            throw new IllegalArgumentException("MCP 渠道需要填连接器和工具名");
        }
        McpServerSpec spec = connectors.specForRead(connector.strip(), null).orElseThrow(() ->
                new IllegalArgumentException("连接器没有可用的公司凭据：" + connector));
        JsonNode args = arguments(cfg.get("arguments"), n);
        mcp.callTool(spec, tool.strip(), args, Duration.ofSeconds(timeout(cfg.get("timeoutSeconds"))));
    }

    private static JsonNode arguments(String raw, Notification n) throws Exception {
        JsonNode base = raw == null || raw.isBlank() ? standard(n) : JSON.readTree(raw);
        return fill(base, n);
    }

    private static ObjectNode standard(Notification n) {
        ObjectNode o = JSON.createObjectNode();
        o.put("id", n.id());
        o.put("title", n.title());
        o.put("body", n.body());
        o.put("severity", n.severity().name().toLowerCase());
        o.put("source", n.source());
        o.put("status", n.status().name().toLowerCase());
        if (n.link() != null) {
            o.put("url", n.link());
        }
        o.put("count", n.count());
        o.set("labels", JSON.valueToTree(n.labels()));
        return o;
    }

    private static JsonNode fill(JsonNode node, Notification n) {
        if (node.isTextual()) {
            return JSON.getNodeFactory().textNode(replace(node.asText(), n));
        }
        if (node.isObject()) {
            ObjectNode copy = JSON.createObjectNode();
            node.fields().forEachRemaining(e -> copy.set(e.getKey(), fill(e.getValue(), n)));
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = JSON.createArrayNode();
            node.forEach(value -> copy.add(fill(value, n)));
            return copy;
        }
        return node;
    }

    private static String replace(String text, Notification n) {
        return text.replace("${id}", n.id())
                .replace("${title}", n.title() == null ? "" : n.title())
                .replace("${body}", n.body() == null ? "" : n.body())
                .replace("${severity}", n.severity().name().toLowerCase())
                .replace("${source}", n.source() == null ? "" : n.source())
                .replace("${status}", n.status().name().toLowerCase())
                .replace("${url}", n.link() == null ? "" : n.link())
                .replace("${count}", String.valueOf(n.count()));
    }

    private static int timeout(String raw) {
        try {
            int seconds = raw == null || raw.isBlank() ? 15 : Integer.parseInt(raw.strip());
            return Math.min(120, Math.max(1, seconds));
        } catch (NumberFormatException e) {
            return 15;
        }
    }
}
