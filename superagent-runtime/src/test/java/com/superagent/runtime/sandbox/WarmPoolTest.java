package com.superagent.runtime.sandbox;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Warm containers: keyed by run shape, oldest evicted when full or too old, 0 = off. */
class WarmPoolTest {

    private static WarmPool.Entry entry(String key, String name, long at) {
        return new WarmPool.Entry(key, name, Path.of("/tmp", name), at);
    }

    @Test
    void entriesAreTakenByKeyAndOldestGoesWhenFullOrExpired() {
        WarmPool pool = new WarmPool(2, Duration.ofMinutes(30));
        assertThat(pool.put(entry("a", "w1", 1000))).isEmpty();
        assertThat(pool.put(entry("b", "w2", 2000))).isEmpty();
        assertThat(pool.size()).isEqualTo(2);

        assertThat(pool.take("a")).extracting(WarmPool.Entry::name).isEqualTo("w1");
        assertThat(pool.take("a")).isNull();
        assertThat(pool.size()).isEqualTo(1);

        assertThat(pool.put(entry("a", "w3", 3000))).isEmpty();
        assertThat(pool.put(entry("c", "w4", 4000))).extracting(WarmPool.Entry::name)
                .as("full: the oldest left is displaced").containsExactly("w2");
        assertThat(pool.take("b")).isNull();

        assertThat(pool.expire(4000 + Duration.ofMinutes(30).toMillis())).extracting(WarmPool.Entry::name)
                .containsExactlyInAnyOrder("w3", "w4");
        assertThat(pool.size()).isZero();
    }

    @Test
    void zeroTurnsThePoolOff() {
        WarmPool pool = new WarmPool(0, Duration.ofMinutes(30));
        assertThat(pool.put(entry("a", "w1", 1000))).extracting(WarmPool.Entry::name).containsExactly("w1");
        assertThat(pool.size()).isZero();
    }
}
