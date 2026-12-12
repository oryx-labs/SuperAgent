package com.superagent.event.channel;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** Every channel provider in the application, by {@code EventSource} type. */
@Component
public class ChannelRegistry {

    private final Map<String, ChannelConnector> byType;

    public ChannelRegistry(Collection<ChannelConnector> connectors) {
        this.byType = connectors.stream().collect(Collectors.toUnmodifiableMap(ChannelConnector::type, c -> c));
    }

    public Optional<ChannelConnector> get(String type) {
        return Optional.ofNullable(byType.get(type));
    }

    public Collection<ChannelConnector> all() {
        return byType.values();
    }
}
