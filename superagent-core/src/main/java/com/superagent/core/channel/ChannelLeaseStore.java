package com.superagent.core.channel;

import java.time.Instant;

/** Who holds a channel's single live connection: taken with a short lease, renewed while alive. */
public interface ChannelLeaseStore {

    /** Takes or keeps the lease and returns its fencing version (&gt; 0), or 0 when another instance holds it. */
    long acquire(String channel, String instance, Instant now, Instant expiresAt);

    boolean renew(String channel, String instance, Instant now, Instant expiresAt);

    boolean owns(String channel, String instance, Instant now);

    /** True when this instance holds the lease at exactly {@code version}: a stale holder's sends are refused. */
    boolean owns(String channel, String instance, Instant now, long version);
}
