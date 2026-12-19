package com.superagent.runtime.sandbox;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bookkeeping of a sandbox's warm containers ({@link DockerSandbox}): containers created ahead for the next run in a
 * workspace, keyed by what that run needs (its mounts, working directory, runtime). Oldest goes first when the pool is
 * full or an entry has sat unused past its lifetime. The caller creates and removes the containers; this only tracks
 * which are there.
 */
final class WarmPool {

    record Entry(String key, String name, Path slot, long createdAt) {
    }

    private final int max;
    private final long ttlMillis;
    private final Map<String, Deque<Entry>> byKey = new LinkedHashMap<>();
    private final Deque<Entry> order = new ArrayDeque<>(); // oldest first

    WarmPool(int max, Duration ttl) {
        this.max = Math.max(0, max);
        this.ttlMillis = ttl.toMillis();
    }

    int max() {
        return max;
    }

    /** The oldest entry for {@code key}, taken out of the pool; null when there is none. */
    synchronized Entry take(String key) {
        Deque<Entry> q = byKey.get(key);
        if (q == null) {
            return null;
        }
        Entry e = q.pollFirst();
        if (q.isEmpty()) {
            byKey.remove(key);
        }
        if (e != null) {
            order.remove(e);
        }
        return e;
    }

    /** Adds {@code e}; returns the entries it displaced (expired, or the oldest when the pool is full) to remove. */
    synchronized List<Entry> put(Entry e) {
        List<Entry> out = expire(e.createdAt());
        if (max == 0) {
            out.add(e);
            return out;
        }
        byKey.computeIfAbsent(e.key(), k -> new ArrayDeque<>()).addLast(e);
        order.addLast(e);
        while (order.size() > max) {
            Entry old = order.pollFirst();
            remove(old);
            out.add(old);
        }
        return out;
    }

    /** Entries older than the lifetime at {@code now}, removed from the pool. */
    synchronized List<Entry> expire(long now) {
        List<Entry> out = new ArrayList<>();
        while (!order.isEmpty() && now - order.peekFirst().createdAt() >= ttlMillis) {
            Entry old = order.pollFirst();
            remove(old);
            out.add(old);
        }
        return out;
    }

    synchronized int size() {
        return order.size();
    }

    private void remove(Entry e) {
        Deque<Entry> q = byKey.get(e.key());
        if (q != null) {
            q.remove(e);
            if (q.isEmpty()) {
                byKey.remove(e.key());
            }
        }
    }
}
