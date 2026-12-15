package com.superagent.storage.jdbc;

import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.QualitySignal;
import com.superagent.core.observability.QualityType;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Live drill of the observability mirror on a real ClickHouse: the DDL is accepted, every table takes its rows, and a
 * trace / span written at start and again at end reads back once, in its final state.
 * Enable with {@code SUPERAGENT_CLICKHOUSE_ACCEPTANCE=1} (server at {@code 127.0.0.1:8123}).
 */
@ExtendWith(InCompany.class)
class ClickHouseObsMirrorAcceptanceIT {

    @Test
    void everyTableTakesItsRowsAndStartEndWritesCollapse() {
        Assumptions.assumeTrue("1".equals(System.getenv("SUPERAGENT_CLICKHOUSE_ACCEPTANCE")),
                "set SUPERAGENT_CLICKHOUSE_ACCEPTANCE=1 with a reachable ClickHouse to run");
        String db = "sa_obs_" + UUID.randomUUID().toString().substring(0, 8);
        jdbc("default").execute("CREATE DATABASE " + db);
        try {
            JdbcTemplate ch = jdbc(db);
            ClickHouseObsMirror mirror = new ClickHouseObsMirror(ch);
            Instant now = Instant.now();
            ObsTrace running = new ObsTrace("task:t1", "TASK", "t1", "ada", "a1", "p1", now, null, ObsStatus.RUNNING,
                    Map.of("title", "写周报"));
            mirror.saveTrace(running);
            mirror.saveTrace(running.ended(ObsStatus.OK, Map.of("title", "写周报", "costUsd", 1.5)));
            ObsSpan span = new ObsSpan("s1", "task:t1", null, ObsKind.MODEL, "turn", "execute", 1, now, null,
                    ObsStatus.RUNNING, null, "claude", "anthropic", 10L, 20L, null, null, null, Map.of("x", 1), 1);
            mirror.saveSpan(span);
            mirror.saveSpan(span.ended(ObsStatus.OK, null));
            mirror.saveModelCall(new ObsModelCall("c1", "task:t1", "s1", "claude", "anthropic", Map.of("input", 3.0),
                    10, 20, 0, 0, 1.5, null, 1200, ObsStatus.OK, null, now));
            mirror.saveQuality(new QualitySignal("q1", "task:t1", "t1", QualityType.SUCCESS, 1, "SYSTEM", null, now));

            assertThat(ch.queryForObject("SELECT status FROM obs_trace FINAL WHERE id = 'task:t1'", String.class))
                    .isEqualTo("OK");
            assertThat(ch.queryForObject("SELECT count() FROM obs_trace FINAL", Long.class)).isEqualTo(1);
            assertThat(ch.queryForObject("SELECT count() FROM obs_span FINAL", Long.class)).isEqualTo(1);
            assertThat(ch.queryForObject("SELECT status FROM obs_span FINAL WHERE id = 's1'", String.class))
                    .isEqualTo("OK");
            assertThat(ch.queryForObject("SELECT cost_usd FROM obs_model_call WHERE id = 'c1'", Double.class))
                    .isEqualTo(1.5);
            assertThat(ch.queryForObject("SELECT company_id FROM obs_quality_signal WHERE id = 'q1'", String.class))
                    .isEqualTo(InCompany.ID);
        } finally {
            jdbc("default").execute("DROP DATABASE IF EXISTS " + db);
        }
    }

    private static JdbcTemplate jdbc(String db) {
        return new JdbcTemplate(new DriverManagerDataSource("jdbc:ch://127.0.0.1:8123/" + db + "?compress=0",
                "default", ""));
    }
}
