package com.superagent.storage.jdbc;

import com.superagent.core.observability.ObsExperimentAssignment;
import com.superagent.core.observability.ObsExperimentConfig;
import com.superagent.core.observability.ObsExperimentStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.Optional;

/** Experiment config (one per company) and the task-to-variant assignment written by the model router. */
public class PgObsExperimentStore implements ObsExperimentStore {

    private final JdbcTemplate jdbc;

    public PgObsExperimentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
        jdbc.update("INSERT INTO obs_experiment_config (company_id, experiment_key, enabled, model_a, model_b, share_b, "
                        + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id) DO UPDATE SET"
                        + " experiment_key = EXCLUDED.experiment_key, enabled = EXCLUDED.enabled,"
                        + " model_a = EXCLUDED.model_a, model_b = EXCLUDED.model_b, share_b = EXCLUDED.share_b,"
                        + " updated_at = EXCLUDED.updated_at", TenantSchema.company(), c.key(), c.enabled(),
                c.modelA(), c.modelB(), c.shareB(), PgTime.ts(Instant.now()));
    }

    private final RowMapper<ObsExperimentAssignment> assignmentMapper = (rs, i) -> new ObsExperimentAssignment(
            rs.getString("task_id"), rs.getString("experiment_key"), rs.getString("variant"), rs.getString("model"),
            PgTime.instant(rs, "created_at"));

    @Override
    public Optional<ObsExperimentAssignment> assignment(String taskId) {
        return jdbc.query("SELECT * FROM obs_experiment_assignment WHERE company_id = ? AND task_id = ?",
                assignmentMapper, TenantSchema.company(), taskId).stream().findFirst();
    }

    @Override
    public void saveAssignment(ObsExperimentAssignment a) {
        jdbc.update("INSERT INTO obs_experiment_assignment (company_id, task_id, experiment_key, variant, model, "
                        + "created_at) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, task_id) DO UPDATE SET"
                        + " experiment_key = EXCLUDED.experiment_key, variant = EXCLUDED.variant,"
                        + " model = EXCLUDED.model, created_at = EXCLUDED.created_at",
                TenantSchema.company(), a.taskId(), a.key(),
                a.variant(), a.model(), PgTime.ts(a.createdAt() == null ? Instant.now() : a.createdAt()));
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
                company, PgTime.ts(from), company, PgTime.ts(from), PgTime.ts(to));
        java.util.List<VariantRow> out = new java.util.ArrayList<>();
        for (VariantRow r : rows) {
            String where = runs + " AND a.experiment_key = ? AND a.variant = ? AND t.duration_ms IS NOT NULL";
            Integer n = jdbc.queryForObject("SELECT COUNT(*)" + where, Integer.class, company, PgTime.ts(from), PgTime.ts(to),
                    r.key(), r.variant());
            long p95 = 0;
            if (n != null && n > 0) {
                int offset = Math.max(0, (int) Math.ceil(n * 0.95) - 1);
                Long v = jdbc.queryForObject("SELECT t.duration_ms" + where + " ORDER BY t.duration_ms LIMIT 1 OFFSET ?",
                        Long.class, company, PgTime.ts(from), PgTime.ts(to), r.key(), r.variant(), offset);
                p95 = v == null ? 0 : v;
            }
            out.add(new VariantRow(r.key(), r.variant(), r.model(), r.runs(), r.done(), r.failed(), r.costUsd(), p95));
        }
        return out;
    }

}
