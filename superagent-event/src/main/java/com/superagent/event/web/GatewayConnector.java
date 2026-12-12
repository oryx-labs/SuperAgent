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

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.Map;

/**
 * Personal WeChat / QQ through a third-party gateway: the gateway pushes a small JSON envelope here and accepts the
 * same shape back. The channel layer stays the same; stability and compliance are the gateway operator's.
 */
abstract class GatewayConnector extends WebChannelConnector {

    private static final Logger log = LoggerFactory.getLogger(GatewayConnector.class);

    protected GatewayConnector(String type, String integrationKey, IntegrationService integrations,
                               ChannelIdentityService identities, EventSourceStore links, InboxService inbox) {
        super(type, integrationKey, integrations, identities, links, inbox);
    }

    @Override
    public String verify(String companyId, Map<String, String> query) {
        return null;
    }

    @Override
    public String receive(String companyId, Map<String, String> query, String body) {
        return TenantContext.call(companyId, () -> {
            if (!ready() || !tokenMatches(query)) {
                return "";
            }
            try {
                JsonNode root = JSON.readTree(body == null ? "{}" : body);
                String from = root.path("from").asText("");
                String text = root.path("text").asText("");
                if (!from.isEmpty() && !text.isBlank()) {
                    deliver(type, from, root.path("senderName").asText(from), text,
                            root.path("messageId").asText(""), root.path("chatId").asText(null), "p2p", body);
                }
            } catch (IOException e) {
                log.warn("{}: unreadable event: {}", type, e.getMessage());
            }
            return "";
        });
    }

    @Override
    public void send(ChannelOutboxMessage message) throws ChannelSendException {
        if (!ready()) {
            throw failure(EventSource.label(type) + "网关未配置完成");
        }
        String url = config("gatewayUrl");
        if (url == null || url.isBlank()) {
            throw failure(EventSource.label(type) + "网关地址没有填");
        }
        EventSource source = linkOf(message, type);
        try {
            String payload = JSON.createObjectNode().put("to", source.ownerExternalId())
                    .put("text", message.body()).toString();
            HttpResponse<String> r = postJson(url, "Bearer " + config("gatewayToken"), payload);
            if (r.statusCode() >= 300) {
                throw new ChannelSendException(EventSource.label(type) + "网关发送失败：HTTP " + r.statusCode(), true);
            }
        } catch (IOException | InterruptedException e) {
            throw failure(EventSource.label(type) + "网关发送失败", e);
        }
    }

    private boolean tokenMatches(Map<String, String> query) {
        String expected = config("gatewayToken");
        return expected != null && expected.equals(query.get("token"));
    }
}
