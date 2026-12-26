package com.superagent.api.chat;

/** Ask for a prediction of the user's next reply after the latest assistant message. */
public record ChatSuggestRequest(String sessionId, String prefix) {

    public ChatSuggestRequest {
        prefix = prefix == null || prefix.isBlank() ? null : prefix.strip();
    }
}
