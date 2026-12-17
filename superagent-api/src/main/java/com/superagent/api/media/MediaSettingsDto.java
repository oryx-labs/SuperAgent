package com.superagent.api.media;

/**
 * Speech-to-text settings: whether channel voice messages are transcribed on arrival (off by default — on demand),
 * and the longest audio one transcription accepts, in minutes.
 */
public record MediaSettingsDto(boolean autoChannel, int maxMinutes) {
}
