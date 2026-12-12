package com.superagent.event.channel;

import com.superagent.core.channel.ChannelLeaseStore;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * One live connection per (company, channel): the holder renews a short lease; a sender checks it still holds the
 * lease, so an instance that lost it (or was replaced) stops putting messages on the wire.
 */
@Service
public class ChannelLeaseService {

    private static final Duration TTL = Duration.ofMinutes(2);

    private final ChannelLeaseStore store;
    private final String instance = UUID.randomUUID().toString();

    public ChannelLeaseService(ChannelLeaseStore store) {
        this.store = store;
    }

    /** The fencing version this instance now holds; 0 when another instance has the lease. */
    public long acquire(String channel) {
        Instant now = Instant.now();
        return store.acquire(channel, instance, now, now.plus(TTL));
    }

    public boolean renew(String channel) {
        Instant now = Instant.now();
        return store.renew(channel, instance, now, now.plus(TTL));
    }

    public boolean owns(String channel) {
        return store.owns(channel, instance, Instant.now());
    }

    /** A connection checks the version it was opened with, so one that lost the lease stops sending. */
    public boolean owns(String channel, long version) {
        return store.owns(channel, instance, Instant.now(), version);
    }

    String instance() {
        return instance;
    }
}
