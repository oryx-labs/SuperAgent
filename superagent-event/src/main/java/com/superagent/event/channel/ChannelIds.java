package com.superagent.event.channel;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Deterministic inbox ids: a redelivered channel message for the same recipient maps to the same row. */
public final class ChannelIds {

    private ChannelIds() {
    }

    public static String messageId(String channel, String externalId, String owner) {
        return UUID.nameUUIDFromBytes((channel + ":" + externalId + ":" + owner).getBytes(StandardCharsets.UTF_8))
                .toString();
    }
}
