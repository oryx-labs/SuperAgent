package com.superagent.knowledge;

import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Searches are counted per day, and a search that found nothing is what makes the hit rate meaningful. */
class KnowledgeRetrievalStatsTest {

    private final Map<String, String> rows = new HashMap<>();
    private final SystemSettingStore store = new SystemSettingStore() {
        @Override public Map<String, String> all() {
            TenantContext.require(); // like the real store: no company context, no read
            return new HashMap<>(rows);
        }

        @Override public void put(String key, String value) {
            TenantContext.require();
            if (value == null) {
                rows.remove(key);
            } else {
                rows.put(key, value);
            }
        }
    };
    private final CompanyStore companies = new CompanyStore() {
        @Override public List<Company> list() {
            return List.of(new Company("acme", "Acme", true, null, Instant.EPOCH, Instant.EPOCH));
        }

        @Override public Optional<Company> find(String id) {
            return list().stream().filter(c -> c.id().equals(id)).findFirst();
        }

        @Override public Company save(Company company) {
            return company;
        }
    };
    private final KnowledgeRetrievalStats stats = new KnowledgeRetrievalStats(store, companies);

    @Test
    void searchesAndWhatTheyFoundAreKeptForTheDay() {
        TenantContext.run("acme", () -> {
            stats.record(3);
            stats.record(0);
            stats.record(1);
        });

        stats.flush();

        TenantContext.run("acme", () -> assertThat(stats.days(7)).singleElement().satisfies(d -> {
            assertThat(d.searches()).isEqualTo(3);
            assertThat(d.found()).as("two of the three returned something").isEqualTo(2);
            assertThat(d.hits()).isEqualTo(4);
            assertThat(d.hitRate()).isCloseTo(2.0 / 3, org.assertj.core.api.Assertions.within(1e-9));
        }));
    }

    @Test
    void flushesAddUpInsteadOfOverwriting() {
        TenantContext.run("acme", () -> stats.record(1));
        stats.flush();
        TenantContext.run("acme", () -> stats.record(0));
        stats.flush();

        TenantContext.run("acme", () -> assertThat(stats.days(7)).singleElement().satisfies(d -> {
            assertThat(d.searches()).isEqualTo(2);
            assertThat(d.found()).isEqualTo(1);
        }));
    }

    @Test
    void oldRowsArePrunedInEachCompany() {
        String old = KnowledgeRetrievalStats.PREFIX
                + LocalDate.now(ZoneOffset.UTC).minusDays(KnowledgeRetrievalStats.KEEP_DAYS + 1);
        rows.put(old, "1,1,1");

        stats.flush();

        assertThat(rows).doesNotContainKey(old);
    }
}
