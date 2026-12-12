package com.superagent.event.channel;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** The channels that accept inbound events on a callback URL, by {@code EventSource} type. */
@Component
public class ChannelWebhookRegistry {

    private final Map<String, ChannelWebhook> byType;

    public ChannelWebhookRegistry(Collection<ChannelWebhook> webhooks) {
        this.byType = webhooks.stream().collect(Collectors.toUnmodifiableMap(ChannelWebhook::type, w -> w));
    }

    public Optional<ChannelWebhook> get(String type) {
        return Optional.ofNullable(byType.get(type));
    }
}
