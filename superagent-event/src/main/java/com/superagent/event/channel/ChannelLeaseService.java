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
    /**
     * This node in the cluster (superagent.node.id, so the lease row says which node holds the connection), plus a
     * per-start suffix: a restarted node must not take over its previous run's lease as if it still held it.
     */
    private final String instance;

    public ChannelLeaseService(ChannelLeaseStore store) {
        this(store, "");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ChannelLeaseService(ChannelLeaseStore store,
                               @org.springframework.beans.factory.annotation.Value("${superagent.node.id:}") String nodeId) {
        this.store = store;
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        this.instance = nodeId == null || nodeId.isBlank() ? UUID.randomUUID().toString() : nodeId.strip() + "/" + suffix;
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
