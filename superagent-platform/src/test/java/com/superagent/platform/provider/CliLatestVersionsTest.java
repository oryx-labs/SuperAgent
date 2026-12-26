package com.superagent.platform.provider;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** The CLI drawer shows the latest published npm version beside the Worker's installed one. */
class CliLatestVersionsTest {

    @Test
    void namesEachClisLatestVersionAndAsksTheRegistryOnlyOnce() {
        AtomicInteger asks = new AtomicInteger();
        CliLatestVersions versions = new CliLatestVersions(pkg -> {
            asks.incrementAndGet();
            return "@anthropic-ai/claude-code".equals(pkg) || "opencode-ai".equals(pkg)
                    ? Optional.of("9.9.9") : Optional.empty();
        });
        Map<String, String> first = versions.latest();
        assertThat(first).containsEntry("claude", "9.9.9").containsEntry("opencode", "9.9.9");
        assertThat(first).doesNotContainKey("codex"); // its package couldn't be asked: left out
        int asked = asks.get();
        assertThat(versions.latest()).isEqualTo(first);
        assertThat(asks.get()).isEqualTo(asked); // cached, not asked again
    }
}
