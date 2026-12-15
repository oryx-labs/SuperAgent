package com.superagent.storage.jdbc;

import com.superagent.core.observability.ObsExperimentAssignment;
import com.superagent.core.observability.ObsExperimentConfig;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(InCompany.class)
class ObsExperimentStoreTest {

    private static MysqlObsExperimentStore store() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:exp-" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        return new MysqlObsExperimentStore(jdbc);
    }

    @Test
    void configAndAssignmentAreStoredPerCompany() {
        MysqlObsExperimentStore store = store();
        store.saveConfig(new ObsExperimentConfig("routing", true, "haiku", "sonnet", 0.3));
        store.saveAssignment(new ObsExperimentAssignment("t1", "routing", "b", "sonnet", Instant.now()));

        assertThat(store.config()).get().satisfies(c -> {
            assertThat(c.key()).isEqualTo("routing");
            assertThat(c.enabled()).isTrue();
            assertThat(c.modelA()).isEqualTo("haiku");
            assertThat(c.modelB()).isEqualTo("sonnet");
            assertThat(c.shareB()).isEqualTo(0.3);
        });
        assertThat(store.assignment("t1")).get().satisfies(a -> {
            assertThat(a.key()).isEqualTo("routing");
            assertThat(a.variant()).isEqualTo("b");
            assertThat(a.model()).isEqualTo("sonnet");
        });

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.config()).isEmpty();
            assertThat(store.assignment("t1")).isEmpty();
        });
    }

    @Test
    void variantsAggregateTheirTasksRunsCostAndP95() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:expv-" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        MysqlObservabilityStore detail = new MysqlObservabilityStore(jdbc);
        MysqlObsExperimentStore store = new MysqlObsExperimentStore(jdbc);
        Instant now = Instant.now();
        for (int i = 1; i <= 4; i++) {
            String variant = i <= 2 ? "a" : "b";
            store.saveAssignment(new ObsExperimentAssignment("t" + i, "routing", variant, i <= 2 ? "haiku" : "sonnet", now));
            detail.saveTrace(new com.superagent.core.observability.ObsTrace("task:t" + i, "TASK", "t" + i, "ada", null,
                    null, now.minusSeconds(60), now.minusSeconds(60).plusSeconds(i * 10L),
                    i == 4 ? com.superagent.core.observability.ObsStatus.ERROR : com.superagent.core.observability.ObsStatus.OK,
                    java.util.Map.of()));
            detail.saveModelCall(new com.superagent.core.observability.ObsModelCall("c" + i, "task:t" + i, null, "m", "p",
                    java.util.Map.of(), 1, 1, 0, 0, i, null, 10, com.superagent.core.observability.ObsStatus.OK, null, now));
        }

        var rows = store.variants(now.minusSeconds(3600), now.plusSeconds(60));

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).satisfies(a -> {
            assertThat(a.variant()).isEqualTo("a");
            assertThat(a.model()).isEqualTo("haiku");
            assertThat(a.runs()).isEqualTo(2);
            assertThat(a.costUsd()).isEqualTo(3.0);
            assertThat(a.p95Ms()).isEqualTo(20_000);
        });
        assertThat(rows.get(1)).satisfies(b -> {
            assertThat(b.done()).isEqualTo(1);
            assertThat(b.failed()).isEqualTo(1);
            assertThat(b.costUsd()).isEqualTo(7.0);
        });
        TenantContext.run(InCompany.OTHER, () -> assertThat(store.variants(now.minusSeconds(3600), now.plusSeconds(60))).isEmpty());
    }
}
