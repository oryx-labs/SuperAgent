package com.superagent.knowledge;

import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Searches are counted per day, and a search that found nothing is what makes the hit rate meaningful. */
class KnowledgeRetrievalStatsTest {

    private final Map<String, String> rows = new HashMap<>();
    private final SystemSettingStore store = new SystemSettingStore() {
        @Override public Map<String, String> all() { return new HashMap<>(rows); }
        @Override public void put(String key, String value) { rows.put(key, value == null ? "" : value); }
    };
    private final KnowledgeRetrievalStats stats = new KnowledgeRetrievalStats(store);

    @Test
    void searchesAndWhatTheyFoundAreKeptForTheDay() {
        TenantContext.run("acme", () -> {
            stats.record(3);
            stats.record(0);
            stats.record(1);
        });

        stats.flush();

        assertThat(stats.days(7)).singleElement().satisfies(d -> {
            assertThat(d.searches()).isEqualTo(3);
            assertThat(d.found()).as("two of the three returned something").isEqualTo(2);
            assertThat(d.hits()).isEqualTo(4);
            assertThat(d.hitRate()).isCloseTo(2.0 / 3, org.assertj.core.api.Assertions.within(1e-9));
        });
    }

    @Test
    void flushesAddUpInsteadOfOverwriting() {
        TenantContext.run("acme", () -> stats.record(1));
        stats.flush();
        TenantContext.run("acme", () -> stats.record(0));
        stats.flush();

        assertThat(stats.days(7)).singleElement().satisfies(d -> {
            assertThat(d.searches()).isEqualTo(2);
            assertThat(d.found()).isEqualTo(1);
        });
    }
}
