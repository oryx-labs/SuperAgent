package com.superagent.cluster;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Without a cluster (unit tests, a module used on its own) a job runs on this node, as before. */
class ClusterJobsTest {

    @Test
    void withoutAClusterTheWorkRunsHere() {
        AtomicInteger runs = new AtomicInteger();
        assertThat(ClusterJobs.run(null, "job:x", runs::incrementAndGet)).isTrue();
        assertThat(ClusterJobs.run(null, "job:x", Duration.ofSeconds(5), runs::incrementAndGet)).isTrue();
        assertThat(runs).hasValue(2);
    }
}
