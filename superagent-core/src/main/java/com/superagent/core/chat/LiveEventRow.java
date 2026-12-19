package com.superagent.core.chat;

/** One event of a live turn's stream ({@code live_event}), numbered per session for replay. */
public record LiveEventRow(long seq, String type, String payload) {
}
