package com.superagent.core.channel;

/** A send that failed: transient failures go back to the queue, the rest end as failed. */
public class ChannelSendException extends Exception {

    private final boolean retryable;

    public ChannelSendException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}
