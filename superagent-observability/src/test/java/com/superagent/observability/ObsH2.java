package com.superagent.observability;

import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.storage.jdbc.PgTestDb;
import com.superagent.storage.jdbc.PgObsExperimentStore;
import com.superagent.storage.jdbc.PgObsStatsStore;
import com.superagent.storage.jdbc.PgObservabilityStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** The real observability stores on a fresh PostgreSQL database, for service tests that run down to SQL. */
final class ObsH2 {

    static final String COMPANY = "acme";

    final PgObservabilityStore detail;
    final PgObsStatsStore stats;
    final PgObsExperimentStore experiments;

    ObsH2() {
        JdbcTemplate jdbc = PgTestDb.fresh("obssvc");
        detail = new PgObservabilityStore(jdbc);
        stats = new PgObsStatsStore(jdbc);
        experiments = new PgObsExperimentStore(jdbc);
    }

    static ObsTrace task(String id, String user, ObsStatus status, Instant start, long ms, Map<String, Object> summary) {
        return new ObsTrace("task:" + id, "TASK", id, user, null, null, start,
                status == ObsStatus.RUNNING ? null : start.plusMillis(ms), status, summary);
    }

    static ObsModelCall call(String trace, String model, double cost, ObsStatus status, Instant at) {
        return new ObsModelCall(UUID.randomUUID().toString(), trace, null, model, "anthropic", Map.of(), 10, 20, 0, 0,
                cost, null, 100, status, status == ObsStatus.ERROR ? "timeout" : null, at);
    }
}
