package com.superagent.core.channel;

/** One channel's way of putting a queued message on the wire. */
public interface ChannelSender {

    /** The {@code EventSource} type, e.g. {@code feishu}. */
    String type();

    /** Throws with {@code retryable} false when the message will never go through (not linked, malformed). */
    void send(ChannelOutboxMessage message) throws ChannelSendException;
}
