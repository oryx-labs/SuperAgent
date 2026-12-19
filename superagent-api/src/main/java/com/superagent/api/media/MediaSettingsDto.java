package com.superagent.api.media;

/**
 * Speech-to-text settings: whether channel voice messages are transcribed on arrival (off by default — on demand),
 * whether audio and video files are transcribed when indexed into the built-in knowledge base (off by default),
 * and the longest audio one transcription accepts, in minutes.
 */
public record MediaSettingsDto(boolean autoChannel, int maxMinutes, boolean indexFiles) {
}
