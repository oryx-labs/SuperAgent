package com.superagent.api.chat;

/** The predicted next reply (at most 120 characters), or an empty string when there is none. */
public record ChatSuggestDto(String suggestion) {

    public ChatSuggestDto {
        suggestion = suggestion == null ? "" : suggestion;
    }
}
