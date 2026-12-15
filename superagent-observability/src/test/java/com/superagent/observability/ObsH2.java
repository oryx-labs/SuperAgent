package com.superagent.observability;

import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.storage.jdbc.MysqlObsExperimentStore;
import com.superagent.storage.jdbc.MysqlObsStatsStore;
import com.superagent.storage.jdbc.MysqlObservabilityStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** The real observability stores on a fresh in-memory H2 (MySQL mode), for service tests that run down to SQL. */
final class ObsH2 {

    static final String COMPANY = "acme";

    final MysqlObservabilityStore detail;
    final MysqlObsStatsStore stats;
    final MysqlObsExperimentStore experiments;

    ObsH2() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:obs-svc-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        detail = new MysqlObservabilityStore(jdbc);
        stats = new MysqlObsStatsStore(jdbc);
        experiments = new MysqlObsExperimentStore(jdbc);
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
