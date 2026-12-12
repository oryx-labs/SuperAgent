package com.superagent.core.channel;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The outgoing queue: enqueue, claim due rows, record the outcome. */
public interface ChannelOutboxStore {

    /** False when the idempotency key already has a row (the message is already queued). */
    boolean enqueue(ChannelOutboxMessage message);

    /** Rows due at {@code now}, moved to {@code sending} so another worker doesn't take them. */
    List<ChannelOutboxMessage> claimDue(Instant now, int limit);

    void save(ChannelOutboxMessage message);

    List<ChannelOutboxMessage> recent(String owner, int limit);

    /** Proactive messages waiting for approval, oldest first. */
    List<ChannelOutboxMessage> proposed(int limit);

    Optional<ChannelOutboxMessage> find(String id);
}
