package com.superagent.storage.jdbc;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.observability.CostRollup;
import com.superagent.core.observability.LatencyRollup;
import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsSlo;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.observability.QualityRollup;
import com.superagent.core.observability.QualitySignal;
import com.superagent.core.observability.QualityType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Traces, spans, model calls, quality signals and their rollups. */
public class PgObservabilityStore implements ObservabilityStore {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };

    private final JdbcTemplate jdbc;

    public PgObservabilityStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // --- trace ---

    private final RowMapper<ObsTrace> traceMapper = (rs, i) -> new ObsTrace(rs.getString("id"), rs.getString("kind"),
            empty(rs.getString("subject_id")), empty(rs.getString("user_id")), empty(rs.getString("agent_id")),
            empty(rs.getString("project_id")), PgTime.instant(rs, "started_at"), PgTime.instant(rs, "ended_at"),
            ObsStatus.valueOf(rs.getString("status")), map(rs.getString("summary")));

    private static final String TRACE_COLUMNS = "(company_id, id, kind, subject_id, user_id, agent_id, project_id, "
            + "started_at, ended_at, status, summary, flow, model, duration_ms, routing) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    /** Work type and model come from the summary, and the duration is kept as a number, so SQL can group and rank. */
    @Override
    public void saveTrace(ObsTrace t) {
        jdbc.update("INSERT INTO obs_trace " + TRACE_COLUMNS + " ON CONFLICT (company_id, id) DO UPDATE SET"
                + " kind = EXCLUDED.kind, subject_id = EXCLUDED.subject_id, user_id = EXCLUDED.user_id,"
                + " agent_id = EXCLUDED.agent_id, project_id = EXCLUDED.project_id, started_at = EXCLUDED.started_at,"
                + " ended_at = EXCLUDED.ended_at, status = EXCLUDED.status, summary = EXCLUDED.summary,"
                + " flow = EXCLUDED.flow, model = EXCLUDED.model, duration_ms = EXCLUDED.duration_ms,"
                + " routing = EXCLUDED.routing",
                TenantSchema.company(), t.id(), t.kind(), nn(t.subjectId()),
                nn(t.userId()), nn(t.agentId()), nn(t.projectId()), PgTime.ts(t.startedAt()), PgTime.ts(t.endedAt()),
                t.status().name(), json(t.summary()), text(t.summary().get("flow")), text(t.summary().get("model")),
                durationMs(t.startedAt(), t.endedAt()), text(t.summary().get("routing")));
    }

    @Override
    public List<ObsTrace> tracesMissingLinks(Instant before, int limit) {
        return jdbc.query("SELECT * FROM obs_trace WHERE company_id = ? AND kind = 'TASK' AND started_at < ? "
                + "AND (agent_id IS NULL OR agent_id = '' OR project_id IS NULL OR project_id = '') "
                + "ORDER BY started_at DESC LIMIT ?", traceMapper, TenantSchema.company(), PgTime.ts(before), limit);
    }

    @Override
    public void setTraceLinks(String traceId, String agentId, String projectId) {
        jdbc.update("UPDATE obs_trace SET agent_id = ?, project_id = ? WHERE company_id = ? AND id = ?",
                nn(agentId), nn(projectId), TenantSchema.company(), traceId);
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Long durationMs(Instant from, Instant to) {
        return from == null || to == null ? null : java.time.Duration.between(from, to).toMillis();
    }

    @Override
    public Optional<ObsTrace> findTrace(String id) {
        return jdbc.query("SELECT * FROM obs_trace WHERE company_id = ? AND id = ?", traceMapper, TenantSchema.company(),
                id).stream().findFirst();
    }

    // --- span ---

    private final RowMapper<ObsSpan> spanMapper = (rs, i) -> new ObsSpan(rs.getString("id"), rs.getString("trace_id"),
            empty(rs.getString("parent_span_id")), ObsKind.valueOf(rs.getString("kind")), rs.getString("name"),
            empty(rs.getString("step")), rs.getInt("attempt"), PgTime.instant(rs, "started_at"), PgTime.instant(rs, "ended_at"),
            ObsStatus.valueOf(rs.getString("status")), empty(rs.getString("error_code")), empty(rs.getString("model")),
            empty(rs.getString("provider")), nullableLong(rs, "tokens_in"), nullableLong(rs, "tokens_out"),
            nullableLong(rs, "tokens_cache_read"), nullableLong(rs, "tokens_cache_write"),
            nullableDouble(rs, "cost_usd"), map(rs.getString("attributes")), rs.getDouble("sample_rate"));

    private static final String SPAN_COLUMNS = "(company_id, id, trace_id, parent_span_id, kind, name, step, attempt, "
            + "started_at, ended_at, status, error_code, model, provider, tokens_in, tokens_out, tokens_cache_read, "
            + "tokens_cache_write, cost_usd, attributes, sample_rate, duration_ms) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @Override
    public void saveSpan(ObsSpan s) {
        jdbc.update("INSERT INTO obs_span " + SPAN_COLUMNS + " ON CONFLICT (company_id, id) DO UPDATE SET"
                + " trace_id = EXCLUDED.trace_id, parent_span_id = EXCLUDED.parent_span_id, kind = EXCLUDED.kind,"
                + " name = EXCLUDED.name, step = EXCLUDED.step, attempt = EXCLUDED.attempt,"
                + " started_at = EXCLUDED.started_at, ended_at = EXCLUDED.ended_at, status = EXCLUDED.status,"
                + " error_code = EXCLUDED.error_code, model = EXCLUDED.model, provider = EXCLUDED.provider,"
                + " tokens_in = EXCLUDED.tokens_in, tokens_out = EXCLUDED.tokens_out,"
                + " tokens_cache_read = EXCLUDED.tokens_cache_read, tokens_cache_write = EXCLUDED.tokens_cache_write,"
                + " cost_usd = EXCLUDED.cost_usd, attributes = EXCLUDED.attributes, sample_rate = EXCLUDED.sample_rate,"
                + " duration_ms = EXCLUDED.duration_ms",
                TenantSchema.company(), s.id(), s.traceId(),
                nn(s.parentSpanId()), s.kind().name(), s.name(), nn(s.step()), s.attempt(), PgTime.ts(s.startedAt()),
                PgTime.ts(s.endedAt()), s.status().name(), nn(s.errorCode()), nn(s.model()), nn(s.provider()), s.tokensIn(),
                s.tokensOut(), s.tokensCacheRead(), s.tokensCacheWrite(), s.costUsd(), json(s.attributes()),
                s.sampleRate(), durationMs(s.startedAt(), s.endedAt()));
    }

    @Override
    public List<ObsSpan> spans(String traceId) {
        return jdbc.query("SELECT * FROM obs_span WHERE company_id = ? AND trace_id = ? ORDER BY started_at, id",
                spanMapper, TenantSchema.company(), traceId);
    }

    // --- model calls ---

    private final RowMapper<ObsModelCall> callMapper = (rs, i) -> new ObsModelCall(rs.getString("id"),
            rs.getString("trace_id"), empty(rs.getString("span_id")), rs.getString("model"), rs.getString("provider"),
            map(rs.getString("price_snapshot")), rs.getLong("tokens_in"), rs.getLong("tokens_out"),
            rs.getLong("tokens_cache_read"), rs.getLong("tokens_cache_write"), rs.getDouble("cost_usd"),
            nullableInt(rs, "ttft_ms"), nullableInt(rs, "total_ms"), ObsStatus.valueOf(rs.getString("status")),
            empty(rs.getString("error_code")), PgTime.instant(rs, "created_at"));

    private static final String CALL_COLUMNS = "(company_id, id, trace_id, span_id, model, provider, price_snapshot, "
            + "tokens_in, tokens_out, tokens_cache_read, tokens_cache_write, cost_usd, ttft_ms, total_ms, status, "
            + "error_code, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @Override
    public void saveModelCall(ObsModelCall c) {
        jdbc.update("INSERT INTO obs_model_call " + CALL_COLUMNS + " ON CONFLICT (company_id, id) DO UPDATE SET"
                + " trace_id = EXCLUDED.trace_id, span_id = EXCLUDED.span_id, model = EXCLUDED.model,"
                + " provider = EXCLUDED.provider, price_snapshot = EXCLUDED.price_snapshot, tokens_in = EXCLUDED.tokens_in,"
                + " tokens_out = EXCLUDED.tokens_out, tokens_cache_read = EXCLUDED.tokens_cache_read,"
                + " tokens_cache_write = EXCLUDED.tokens_cache_write, cost_usd = EXCLUDED.cost_usd,"
                + " ttft_ms = EXCLUDED.ttft_ms, total_ms = EXCLUDED.total_ms, status = EXCLUDED.status,"
                + " error_code = EXCLUDED.error_code, created_at = EXCLUDED.created_at",
                TenantSchema.company(), c.id(), c.traceId(),
                nn(c.spanId()), c.model(), c.provider(), json(c.priceSnapshot()), c.tokensIn(), c.tokensOut(),
                c.tokensCacheRead(), c.tokensCacheWrite(), c.costUsd(), c.ttftMs(), c.totalMs(), c.status().name(),
                nn(c.errorCode()), PgTime.ts(c.createdAt()));
    }

    @Override
    public List<ObsModelCall> modelCalls(String traceId) {
        return jdbc.query("SELECT * FROM obs_model_call WHERE company_id = ? AND trace_id = ? ORDER BY created_at, id",
                callMapper, TenantSchema.company(), traceId);
    }

    // --- quality ---

    /** Null for a type this version doesn't know (written by a newer one, read after a rollback): the callers skip it. */
    private final RowMapper<QualitySignal> qualityMapper = (rs, i) -> {
        QualityType type = qualityType(rs.getString("type"));
        return type == null ? null : new QualitySignal(rs.getString("id"), rs.getString("trace_id"),
                empty(rs.getString("task_id")), type, rs.getDouble("signal_value"), rs.getString("source"),
                nullableDouble(rs, "confidence"), PgTime.instant(rs, "created_at"));
    };

    private static QualityType qualityType(String name) {
        try {
            return QualityType.valueOf(name);
        } catch (IllegalArgumentException | NullPointerException e) {
            return null;
        }
    }

    private static final String QUALITY_COLUMNS = "(company_id, id, trace_id, task_id, type, signal_value, source, "
            + "confidence, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @Override
    public void saveQuality(QualitySignal q) {
        jdbc.update("INSERT INTO obs_quality_signal " + QUALITY_COLUMNS + " ON CONFLICT (company_id, id) DO UPDATE SET"
                + " trace_id = EXCLUDED.trace_id, task_id = EXCLUDED.task_id, type = EXCLUDED.type,"
                + " signal_value = EXCLUDED.signal_value, source = EXCLUDED.source, confidence = EXCLUDED.confidence,"
                + " created_at = EXCLUDED.created_at",
                TenantSchema.company(), q.id(), q.traceId(),
                nn(q.taskId()), q.type().name(), q.value(), q.source(), q.confidence(), PgTime.ts(q.createdAt()));
    }

    @Override
    public List<QualitySignal> qualitySignals(String traceId) {
        return known(jdbc.query("SELECT * FROM obs_quality_signal WHERE company_id = ? AND trace_id = ? ORDER BY created_at, id",
                qualityMapper, TenantSchema.company(), traceId));
    }

    private static List<QualitySignal> known(List<QualitySignal> rows) {
        return rows.stream().filter(java.util.Objects::nonNull).toList();
    }

    // --- ranges ---

    @Override
    public List<ObsTrace> traces(Instant from, Instant to, String userId, ObsStatus status, int limit) {
        return traces(from, to, userId, status, null, limit);
    }

    @Override
    public List<ObsTrace> traces(Instant from, Instant to, String userId, ObsStatus status, String isolation, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM obs_trace WHERE company_id = ? AND started_at >= ? "
                + "AND started_at <= ?");
        List<Object> args = new ArrayList<>();
        args.add(TenantSchema.company());
        args.add(PgTime.ts(from));
        args.add(PgTime.ts(to));
        if (userId != null && !userId.isBlank()) {
            sql.append(" AND user_id = ?");
            args.add(userId);
        }
        if (status != null) {
            sql.append(" AND status = ?");
            args.add(status.name());
        }
        if (isolation != null && !isolation.isBlank()) {
            sql.append(" AND EXISTS (SELECT 1 FROM obs_span s WHERE s.company_id = obs_trace.company_id"
                    + " AND s.trace_id = obs_trace.id AND s.kind = 'WORKER'"
                    + " AND s.attributes::jsonb ->> 'worker.isolation' = ?)");
            args.add(isolation);
        }
        sql.append(" ORDER BY started_at DESC LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), traceMapper, args.toArray());
    }

    @Override
    public List<ObsModelCall> modelCallsBetween(Instant from, Instant to, int limit) {
        return jdbc.query("SELECT * FROM obs_model_call WHERE company_id = ? AND created_at >= ? AND created_at <= ? "
                + "ORDER BY created_at DESC LIMIT ?", callMapper, TenantSchema.company(), PgTime.ts(from), PgTime.ts(to), limit);
    }

    @Override
    public List<ObsSpan> spansBetween(Instant from, Instant to, ObsKind kind, int limit) {
        if (kind == null) {
            return jdbc.query("SELECT * FROM obs_span WHERE company_id = ? AND started_at >= ? AND started_at <= ? "
                            + "ORDER BY started_at DESC LIMIT ?", spanMapper, TenantSchema.company(), PgTime.ts(from),
                    PgTime.ts(to), limit);
        }
        return jdbc.query("SELECT * FROM obs_span WHERE company_id = ? AND started_at >= ? AND started_at <= ? "
                        + "AND kind = ? ORDER BY started_at DESC LIMIT ?", spanMapper, TenantSchema.company(),
                PgTime.ts(from), PgTime.ts(to), kind.name(), limit);
    }

    @Override
    public List<QualitySignal> qualityBetween(Instant from, Instant to, int limit) {
        return known(jdbc.query("SELECT * FROM obs_quality_signal WHERE company_id = ? AND created_at >= ? AND created_at <= ? "
                + "ORDER BY created_at DESC LIMIT ?", qualityMapper, TenantSchema.company(), PgTime.ts(from), PgTime.ts(to), limit));
    }

    @Override
    public int deleteDetailBefore(Instant cutoff) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM obs_quality_signal WHERE company_id = ? AND created_at < ?", company, PgTime.ts(cutoff));
        jdbc.update("DELETE FROM obs_model_call WHERE company_id = ? AND created_at < ?", company, PgTime.ts(cutoff));
        jdbc.update("DELETE FROM obs_span WHERE company_id = ? AND started_at < ?", company, PgTime.ts(cutoff));
        return jdbc.update("DELETE FROM obs_trace WHERE company_id = ? AND started_at < ?", company, PgTime.ts(cutoff));
    }

    // --- rollups ---

    private final RowMapper<CostRollup> costRollupMapper = (rs, i) -> new CostRollup(PgTime.instant(rs, "bucket_start"),
            rs.getString("bucket"), rs.getString("rollup_key"), rs.getInt("calls"), rs.getDouble("cost_usd"),
            rs.getLong("tokens_in"), rs.getLong("tokens_out"));

    @Override
    public void saveCostRollup(CostRollup r) {
        jdbc.update("INSERT INTO obs_cost_rollup (company_id, bucket_start, bucket, rollup_key, calls, cost_usd, "
                        + "tokens_in, tokens_out) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, bucket, bucket_start, rollup_key) DO UPDATE SET"
                        + " calls = EXCLUDED.calls, cost_usd = EXCLUDED.cost_usd, tokens_in = EXCLUDED.tokens_in,"
                        + " tokens_out = EXCLUDED.tokens_out", TenantSchema.company(),
                PgTime.ts(r.bucketStart()), r.bucket(), r.key(), r.calls(), r.costUsd(), r.tokensIn(), r.tokensOut());
    }

    @Override
    public void saveLatencyRollup(LatencyRollup r) {
        jdbc.update("INSERT INTO obs_latency_rollup (company_id, bucket_start, bucket, segment, count, p50_ms, p95_ms, "
                        + "p99_ms) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, bucket, bucket_start, segment) DO UPDATE SET"
                        + " count = EXCLUDED.count, p50_ms = EXCLUDED.p50_ms, p95_ms = EXCLUDED.p95_ms,"
                        + " p99_ms = EXCLUDED.p99_ms", TenantSchema.company(), PgTime.ts(r.bucketStart()),
                r.bucket(), r.segment(), r.count(), r.p50Ms(), r.p95Ms(), r.p99Ms());
    }

    @Override
    public void saveQualityRollup(QualityRollup r) {
        jdbc.update("INSERT INTO obs_quality_rollup (company_id, bucket_start, bucket, flow, model, signal_type, "
                        + "count, sum_value) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, bucket, bucket_start, flow, model, signal_type) DO UPDATE SET"
                        + " count = EXCLUDED.count, sum_value = EXCLUDED.sum_value", TenantSchema.company(),
                PgTime.ts(r.bucketStart()), r.bucket(), nn(r.flow()), nn(r.model()), r.type(), r.count(), r.sum());
    }

    @Override
    public List<QualityRollup> qualityRollups(String bucket, Instant from, Instant to, int limit) {
        return jdbc.query("SELECT * FROM obs_quality_rollup WHERE company_id = ? AND bucket = ? AND bucket_start >= ? "
                        + "AND bucket_start <= ? ORDER BY bucket_start DESC LIMIT ?",
                (rs, i) -> new QualityRollup(PgTime.instant(rs, "bucket_start"), rs.getString("bucket"), empty(rs.getString("flow")),
                        empty(rs.getString("model")), rs.getString("signal_type"), rs.getInt("count"), rs.getDouble("sum_value")),
                TenantSchema.company(), bucket, PgTime.ts(from), PgTime.ts(to), limit);
    }

    @Override
    public List<CostRollup> costRollups(String bucket, Instant from, Instant to, int limit) {
        return jdbc.query("SELECT * FROM obs_cost_rollup WHERE company_id = ? AND bucket = ? AND bucket_start >= ? "
                        + "AND bucket_start <= ? ORDER BY bucket_start DESC, rollup_key LIMIT ?", costRollupMapper,
                TenantSchema.company(), bucket, PgTime.ts(from), PgTime.ts(to), limit);
    }

    private final RowMapper<ObsSlo> sloMapper = (rs, i) -> new ObsSlo(rs.getString("name"),
            rs.getInt("window_days"), rs.getDouble("target_success_rate"), rs.getLong("p95_budget_ms"),
            rs.getBoolean("enabled"));

    @Override
    public Optional<ObsSlo> findSlo() {
        return jdbc.query("SELECT * FROM obs_slo WHERE company_id = ?", sloMapper, TenantSchema.company()).stream()
                .findFirst();
    }

    @Override
    public void saveSlo(ObsSlo slo) {
        jdbc.update("INSERT INTO obs_slo (company_id, name, window_days, target_success_rate, p95_budget_ms, "
                        + "enabled, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id) DO UPDATE SET"
                        + " name = EXCLUDED.name, window_days = EXCLUDED.window_days,"
                        + " target_success_rate = EXCLUDED.target_success_rate, p95_budget_ms = EXCLUDED.p95_budget_ms,"
                        + " enabled = EXCLUDED.enabled, updated_at = EXCLUDED.updated_at", TenantSchema.company(), slo.name(),
                slo.windowDays(), slo.targetSuccessRate(), slo.p95BudgetMs(), slo.enabled(), PgTime.ts(Instant.now()));
    }

    private final RowMapper<LatencyRollup> latencyRollupMapper = (rs, i) -> new LatencyRollup(PgTime.instant(rs, "bucket_start"),
            rs.getString("bucket"), rs.getString("segment"), rs.getInt("count"), rs.getLong("p50_ms"),
            rs.getLong("p95_ms"), rs.getLong("p99_ms"));

    @Override
    public List<LatencyRollup> latencyRollups(String bucket, Instant from, Instant to, int limit) {
        return jdbc.query("SELECT * FROM obs_latency_rollup WHERE company_id = ? AND bucket = ? AND bucket_start >= ? "
                        + "AND bucket_start <= ? ORDER BY bucket_start DESC LIMIT ?", latencyRollupMapper,
                TenantSchema.company(), bucket, PgTime.ts(from), PgTime.ts(to), limit);
    }

    @Override
    public int deleteRollupsBefore(Instant cutoff) {
        String company = TenantSchema.company();
        int n = 0;
        for (String table : List.of("obs_cost_rollup", "obs_latency_rollup", "obs_quality_rollup")) {
            n += jdbc.update("DELETE FROM " + table + " WHERE company_id = ? AND bucket_start < ?", company, PgTime.ts(cutoff));
        }
        return n;
    }

    // --- helpers ---

    private static String json(Object value) {
        try {
            return JSON.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception e) {
            throw new IllegalStateException("cannot encode observability field", e);
        }
    }

    private static Map<String, Object> map(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            return JSON.readValue(raw, MAP);
        } catch (Exception e) {
            return Map.of();
        }
    }


    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : v;
    }

    private static String nn(String s) {
        return s == null ? "" : s;
    }

    private static String empty(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
