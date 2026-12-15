package com.superagent.core.channel;

/** One channel's way of putting a queued message on the wire. */
public interface ChannelSender {

    /** The {@code EventSource} type, e.g. {@code feishu}. */
    String type();

    /** Throws with {@code retryable} false when the message will never go through (not linked, malformed). */
    void send(ChannelOutboxMessage message) throws ChannelSendException;

    /**
     * Sends and returns the channel's id for the message it just posted, when the channel gives one (Feishu does);
     * null otherwise. The queue keeps it, so a later read / delivery event can be traced back to this message.
     */
    default String sendForId(ChannelOutboxMessage message) throws ChannelSendException {
        send(message);
        return null;
    }
}
