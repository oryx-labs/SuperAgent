package com.superagent.cost;

import com.superagent.core.settings.SystemSettingStore;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Profiles are validated on the way in and read back as written; a bad tag or score is refused, not stored. */
class ModelCapabilitiesTest {

    private final Map<String, String> rows = new HashMap<>();
    private final SystemSettingStore store = new SystemSettingStore() {
        @Override public Map<String, String> all() { return new HashMap<>(rows); }
        @Override public void put(String key, String value) { rows.put(key, value == null ? "" : value); }
    };
    private final ModelCapabilities caps = new ModelCapabilities(store);

    @Test
    void aProfileIsSavedWithItsScoresModalitiesAndVersion() {
        caps.update("opus", Map.of("coding", 0.9, "chinese", 0.7), List.of("text", "vision"), 200_000, "主力");

        var saved = caps.get("opus").orElseThrow();
        assertThat(saved.scores()).containsEntry("coding", 0.9);
        assertThat(saved.modalities()).contains("vision");
        assertThat(saved.maxContextTokens()).isEqualTo(200_000);
        assertThat(saved.version()).isEqualTo(1);

        caps.update("opus", Map.of("coding", 0.8), List.of("text"), null, null);
        assertThat(caps.get("opus").orElseThrow().version()).as("a change bumps the version").isEqualTo(2);
    }

    @Test
    void anUnknownTagOrAnOutOfRangeScoreIsRefused() {
        assertThatThrownBy(() -> caps.update("opus", Map.of("magic", 0.5), List.of(), null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("magic");
        assertThatThrownBy(() -> caps.update("opus", Map.of("coding", 1.5), List.of(), null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("0 到 1");
        assertThatThrownBy(() -> caps.update("opus", Map.of(), List.of("telepathy"), null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("telepathy");
        assertThat(caps.all()).isEmpty();
    }

    @Test
    void aProfileKeepsWhereItCameFromHowSureItIsAndWhenToLookAgain() {
        caps.update("opus", Map.of("coding", 0.9), List.of("text"), null, "主力",
                "近 30 天任务结果", 0.6, "admin", java.time.Instant.now().minus(java.time.Duration.ofDays(1)));

        var saved = caps.get("opus").orElseThrow();
        assertThat(saved.source()).isEqualTo("近 30 天任务结果");
        assertThat(saved.confidence()).isEqualTo(0.6);
        assertThat(saved.overdue()).as("the review date has passed").isTrue();

        caps.update("opus", Map.of("coding", 0.8), List.of("text"), null, "复核过",
                "人工复核", 1, "admin", java.time.Instant.now().plus(java.time.Duration.ofDays(90)));
        assertThat(caps.get("opus").orElseThrow().overdue()).isFalse();
    }

    @Test
    void removingAProfileMakesTheModelUnknownAgain() {
        caps.update("opus", Map.of("coding", 0.9), List.of(), null, null);
        caps.remove("opus");

        assertThat(caps.get("opus")).isEmpty();
        assertThat(caps.all()).isEmpty();
    }
}
