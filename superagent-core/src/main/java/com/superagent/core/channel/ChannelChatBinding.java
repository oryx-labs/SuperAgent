package com.superagent.core.channel;

import java.time.Instant;

/** A chat bound to a project: group messages that don't mention a person go to the project's inbox. */
public record ChannelChatBinding(
        String channel,
        String externalChatId,
        String projectId,
        String boundBy,
        Instant createdAt,
        Instant updatedAt,
        /** A group robot's webhook for this chat (DingTalk / WeCom), when one was configured. */
        String robotWebhook) {

    public ChannelChatBinding(String channel, String externalChatId, String projectId, String boundBy,
                              Instant createdAt, Instant updatedAt) {
        this(channel, externalChatId, projectId, boundBy, createdAt, updatedAt, null);
    }

    public ChannelChatBinding withRobotWebhook(String webhook) {
        return new ChannelChatBinding(channel, externalChatId, projectId, boundBy, createdAt, Instant.now(), webhook);
    }
}
