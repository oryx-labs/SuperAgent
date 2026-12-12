package com.superagent.event.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.channel.ChannelOutboxMessage;
import com.superagent.core.channel.ChannelSendException;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.EventSourceStore;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.tenant.TenantContext;
import com.superagent.event.InboxService;
import com.superagent.event.channel.ChannelCapabilities;
import com.superagent.event.channel.ChannelConnector;
import com.superagent.event.channel.ChannelIdentityService;
import com.superagent.event.channel.ChannelIds;
import com.superagent.core.channel.ChannelSender;
import com.superagent.event.channel.ChannelWebhook;
import com.superagent.platform.integration.IntegrationService;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

/** Shared plumbing for webhook channels: company config, bind codes, inbox delivery and one JSON POST. */
abstract class WebChannelConnector implements ChannelConnector, ChannelWebhook, ChannelSender {

    protected static final ObjectMapper JSON = new ObjectMapper();

    protected final String type;
    protected final String integrationKey;
    protected final IntegrationService integrations;
    protected final ChannelIdentityService identities;
    protected final EventSourceStore links;
    protected final InboxService inbox;
    protected final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    protected WebChannelConnector(String type, String integrationKey, IntegrationService integrations,
                                  ChannelIdentityService identities, EventSourceStore links, InboxService inbox) {
        this.type = type;
        this.integrationKey = integrationKey;
        this.integrations = integrations;
        this.identities = identities;
        this.links = links;
        this.inbox = inbox;
    }

    @Override
    public String type() {
        return type;
    }

    @Override
    public ChannelCapabilities capabilities() {
        return ChannelCapabilities.of(type);
    }

    protected String config(String field) {
        return integrations.value(integrationKey, field).orElse(null);
    }

    protected boolean ready() {
        return integrations.ready(integrationKey);
    }

    /** Handles "绑定 CODE" and stores the message for the linked employee; returns the employee, or null. */
    protected String deliver(String appId, String senderId, String senderName, String text, String externalId,
                             String chatId, String chatType, String raw) {
        ChannelIdentityService.BindResult bind = identities.bind(type, TenantContext.require(), appId, senderId, text);
        if (bind.outcome() != ChannelIdentityService.Bind.NOT_A_BIND) {
            return null;
        }
        String owner = identities.ownerOf(type, appId, senderId).orElse(null);
        if (owner == null) {
            return null;
        }
        EventSource source = links.find(owner, type).orElse(null);
        if (source == null || !source.enabled()) {
            return null;
        }
        InboxEvent e = new InboxEvent(ChannelIds.messageId(type, externalId, owner), owner, type, externalId,
                chatId, null, chatType, null, senderId, senderName, text, true, raw, EventPriority.P2, null, false,
                null, Instant.now(), Instant.now(), Instant.now(), "text", externalId, "user", null, null, null,
                null, null);
        inbox.ingest(source, e, true, false);
        return owner;
    }

    protected HttpResponse<String> postJson(String url, String authorization, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (authorization != null) {
            b.header("Authorization", authorization);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    protected HttpResponse<String> get(String url) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** A binary download (a media URL); null on a non-2xx answer. Redirects are followed, as media URLs often move. */
    protected byte[] getBytes(String url) throws IOException, InterruptedException {
        HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        return r.statusCode() >= 300 ? null : r.body();
    }

    protected static String bodyOf(HttpResponse<String> response) {
        return response.body() == null ? "" : response.body();
    }

    protected static String enc(String s) {
        return java.net.URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    protected ChannelSendException failure(String what, Exception e) {
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        return new ChannelSendException(what + "：" + e.getMessage(), true);
    }

    protected ChannelSendException failure(String what) {
        return new ChannelSendException(what, false);
    }

    /** The message to send needs a linked account under this app; null when it has none. */
    protected EventSource linkOf(ChannelOutboxMessage message, String appId) throws ChannelSendException {
        EventSource source = links.find(message.owner(), type).orElse(null);
        if (source == null || !source.enabled()) {
            throw failure("该员工没有启用" + EventSource.label(type));
        }
        if (!source.linkedTo(appId)) {
            throw failure("该员工还没有关联" + EventSource.label(type));
        }
        return source;
    }
}
