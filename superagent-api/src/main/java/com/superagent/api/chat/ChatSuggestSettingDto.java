package com.superagent.api.chat;

/** Whether next-reply prediction is on for the signed-in user (off by default). */
public record ChatSuggestSettingDto(boolean enabled) {
}
