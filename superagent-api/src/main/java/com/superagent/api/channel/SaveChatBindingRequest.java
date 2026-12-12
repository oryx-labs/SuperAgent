package com.superagent.api.channel;

/** Bind a chat to a project: group messages that don't mention a person go to that project's inbox. */
public record SaveChatBindingRequest(String channel, String chatId, String projectId, String robotWebhook) {
}
