package com.superagent.api.channel;

/** One message to a group robot webhook: text or Markdown, aimed at a chat bound to a project. */
public record RobotMessageRequest(String channel, String chatId, String text, Boolean markdown) {
}
