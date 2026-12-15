package com.superagent.storage.jdbc;

import com.superagent.core.observability.ObsExperimentAssignment;
import com.superagent.core.observability.ObsExperimentConfig;
import com.superagent.core.observability.ObsExperimentStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/** MySQL experiment config (one per company) and the task-to-variant assignment written by the model router. */
public class MysqlObsExperimentStore implements ObsExperimentStore {

    private final JdbcTemplate jdbc;

    public MysqlObsExperimentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS obs_experiment_config (
                  company_id    VARCHAR(64)  NOT NULL PRIMARY KEY,
                  experiment_key VARCHAR(100) NOT NULL,
                  enabled       TINYINT(1)   NOT NULL DEFAULT 0,
                  model_a       VARCHAR(100) NOT NULL,
                  model_b       VARCHAR(100) NOT NULL,
                  share_b       DOUBLE       NOT NULL DEFAULT 0.5,
                  updated_at    DATETIME(3)  NOT NULL
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS obs_experiment_assignment (
                  company_id    VARCHAR(64)  NOT NULL,
                  task_id       VARCHAR(64)  NOT NULL,
                  experiment_key VARCHAR(100) NOT NULL,
                  variant       VARCHAR(16)  NOT NULL,
                  model         VARCHAR(100) NOT NULL,
                  created_at    DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, task_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
    }

    private final RowMapper<ObsExperimentConfig> configMapper = (rs, i) -> new ObsExperimentConfig(
            rs.getString("experiment_key"), rs.getBoolean("enabled"), rs.getString("model_a"),
            rs.getString("model_b"), rs.getDouble("share_b"));

    @Override
    public Optional<ObsExperimentConfig> config() {
        return jdbc.query("SELECT * FROM obs_experiment_config WHERE company_id = ?", configMapper,
                TenantSchema.company()).stream().findFirst();
    }

    @Override
    public void saveConfig(ObsExperimentConfig c) {
        jdbc.update("REPLACE INTO obs_experiment_config (company_id, experiment_key, enabled, model_a, model_b, share_b, "
                        + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)", TenantSchema.company(), c.key(), c.enabled(),
                c.modelA(), c.modelB(), c.shareB(), utc(Instant.now()));
    }

    private final RowMapper<ObsExperimentAssignment> assignmentMapper = (rs, i) -> new ObsExperimentAssignment(
            rs.getString("task_id"), rs.getString("experiment_key"), rs.getString("variant"), rs.getString("model"),
            instant(rs, "created_at"));

    @Override
    public Optional<ObsExperimentAssignment> assignment(String taskId) {
        return jdbc.query("SELECT * FROM obs_experiment_assignment WHERE company_id = ? AND task_id = ?",
                assignmentMapper, TenantSchema.company(), taskId).stream().findFirst();
    }

    @Override
    public void saveAssignment(ObsExperimentAssignment a) {
        jdbc.update("REPLACE INTO obs_experiment_assignment (company_id, task_id, experiment_key, variant, model, "
                        + "created_at) VALUES (?, ?, ?, ?, ?, ?)", TenantSchema.company(), a.taskId(), a.key(),
                a.variant(), a.model(), utc(a.createdAt() == null ? Instant.now() : a.createdAt()));
    }

    @Override
    public java.util.List<VariantRow> variants(Instant from, Instant to) {
        String company = TenantSchema.company();
        String runs = " FROM obs_experiment_assignment a JOIN obs_trace t ON t.company_id = a.company_id "
                + "AND t.id = CONCAT('task:', a.task_id) WHERE a.company_id = ? AND a.created_at >= ? AND a.created_at <= ?";
        java.util.List<VariantRow> rows = jdbc.query("SELECT a.experiment_key, a.variant, a.model, COUNT(*), "
                        + "SUM(CASE WHEN t.status = 'OK' THEN 1 ELSE 0 END), SUM(CASE WHEN t.status = 'ERROR' THEN 1 ELSE 0 END), "
                        + "COALESCE(SUM(c.cost), 0) FROM obs_experiment_assignment a JOIN obs_trace t "
                        + "ON t.company_id = a.company_id AND t.id = CONCAT('task:', a.task_id) LEFT JOIN "
                        + "(SELECT trace_id, SUM(cost_usd) cost FROM obs_model_call WHERE company_id = ? AND created_at >= ? "
                        + "GROUP BY trace_id) c ON c.trace_id = t.id WHERE a.company_id = ? AND a.created_at >= ? "
                        + "AND a.created_at <= ? GROUP BY a.experiment_key, a.variant, a.model "
                        + "ORDER BY a.experiment_key, a.variant",
                (rs, i) -> new VariantRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5),
                        rs.getInt(6), rs.getDouble(7), 0),
                company, utc(from), company, utc(from), utc(to));
        java.util.List<VariantRow> out = new java.util.ArrayList<>();
        for (VariantRow r : rows) {
            String where = runs + " AND a.experiment_key = ? AND a.variant = ? AND t.duration_ms IS NOT NULL";
            Integer n = jdbc.queryForObject("SELECT COUNT(*)" + where, Integer.class, company, utc(from), utc(to),
                    r.key(), r.variant());
            long p95 = 0;
            if (n != null && n > 0) {
                int offset = Math.max(0, (int) Math.ceil(n * 0.95) - 1);
                Long v = jdbc.queryForObject("SELECT t.duration_ms" + where + " ORDER BY t.duration_ms LIMIT 1 OFFSET ?",
                        Long.class, company, utc(from), utc(to), r.key(), r.variant(), offset);
                p95 = v == null ? 0 : v;
            }
            out.add(new VariantRow(r.key(), r.variant(), r.model(), r.runs(), r.done(), r.failed(), r.costUsd(), p95));
        }
        return out;
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        LocalDateTime v = rs.getObject(column, LocalDateTime.class);
        return v == null ? null : v.toInstant(ZoneOffset.UTC);
    }
}
