package com.superagent.storage.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.QualitySignal;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;

/**
 * The observability detail, also in ClickHouse: for long-lived, high-cardinality analysis. A trace and a span are
 * written twice (when they start and when they end), so those tables keep the latest version of each row; model calls
 * and quality signals are written once and only appended.
 */
class ClickHouseObsMirror {

    static final String TRACE_DDL = """
            CREATE TABLE IF NOT EXISTS obs_trace (
              company_id String, id String, kind String, subject_id String, user_id String, agent_id String,
              project_id String, started_at DateTime64(3, 'UTC'), ended_at Nullable(DateTime64(3, 'UTC')),
              status String, summary String, version DateTime64(3, 'UTC')
            ) ENGINE = ReplacingMergeTree(version)
            ORDER BY (company_id, id)
            """;
    static final String SPAN_DDL = """
            CREATE TABLE IF NOT EXISTS obs_span (
              company_id String, id String, trace_id String, parent_span_id String,
              kind String, name String, step String, attempt Int32,
              started_at DateTime64(3, 'UTC'), ended_at Nullable(DateTime64(3, 'UTC')),
              status String, error_code String, model String, provider String,
              tokens_in Nullable(Int64), tokens_out Nullable(Int64),
              tokens_cache_read Nullable(Int64), tokens_cache_write Nullable(Int64),
              cost_usd Nullable(Float64), attributes String, sample_rate Float64, version DateTime64(3, 'UTC')
            ) ENGINE = ReplacingMergeTree(version)
            ORDER BY (company_id, id)
            """;
    static final String CALL_DDL = """
            CREATE TABLE IF NOT EXISTS obs_model_call (
              company_id String, id String, trace_id String, span_id String, model String, provider String,
              price_snapshot String, tokens_in Int64, tokens_out Int64, tokens_cache_read Int64,
              tokens_cache_write Int64, cost_usd Float64, ttft_ms Nullable(Int32), total_ms Nullable(Int32),
              status String, error_code String, created_at DateTime64(3, 'UTC')
            ) ENGINE = MergeTree
            ORDER BY (company_id, created_at, id)
            """;
    static final String QUALITY_DDL = """
            CREATE TABLE IF NOT EXISTS obs_quality_signal (
              company_id String, id String, trace_id String, task_id String, type String, signal_value Float64,
              source String, confidence Nullable(Float64), created_at DateTime64(3, 'UTC')
            ) ENGINE = MergeTree
            ORDER BY (company_id, created_at, id)
            """;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;

    ClickHouseObsMirror(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        jdbc.execute(TRACE_DDL);
        jdbc.execute(SPAN_DDL);
        jdbc.execute(CALL_DDL);
        jdbc.execute(QUALITY_DDL);
    }

    void saveTrace(ObsTrace t) {
        jdbc.update("INSERT INTO obs_trace (company_id, id, kind, subject_id, user_id, agent_id, project_id, started_at, "
                        + "ended_at, status, summary, version) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), t.id(), t.kind(), nn(t.subjectId()), nn(t.userId()), nn(t.agentId()),
                nn(t.projectId()), utc(t.startedAt()), utc(t.endedAt()), t.status().name(), json(t.summary()),
                utc(Instant.now()));
    }

    void saveSpan(ObsSpan s) {
        jdbc.update("INSERT INTO obs_span (company_id, id, trace_id, parent_span_id, kind, name, step, attempt, "
                        + "started_at, ended_at, status, error_code, model, provider, tokens_in, tokens_out, "
                        + "tokens_cache_read, tokens_cache_write, cost_usd, attributes, sample_rate, version) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), s.id(), s.traceId(), nn(s.parentSpanId()), s.kind().name(), s.name(),
                nn(s.step()), s.attempt(), utc(s.startedAt()), utc(s.endedAt()), s.status().name(),
                nn(s.errorCode()), nn(s.model()), nn(s.provider()), s.tokensIn(), s.tokensOut(),
                s.tokensCacheRead(), s.tokensCacheWrite(), s.costUsd(), json(s.attributes()), s.sampleRate(),
                utc(Instant.now()));
    }

    void saveModelCall(ObsModelCall c) {
        jdbc.update("INSERT INTO obs_model_call (company_id, id, trace_id, span_id, model, provider, price_snapshot, "
                        + "tokens_in, tokens_out, tokens_cache_read, tokens_cache_write, cost_usd, ttft_ms, total_ms, "
                        + "status, error_code, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), c.id(), c.traceId(), nn(c.spanId()), nn(c.model()), nn(c.provider()),
                json(c.priceSnapshot()), c.tokensIn(), c.tokensOut(), c.tokensCacheRead(), c.tokensCacheWrite(),
                c.costUsd(), c.ttftMs(), c.totalMs(), c.status().name(), nn(c.errorCode()), utc(c.createdAt()));
    }

    void saveQuality(QualitySignal q) {
        jdbc.update("INSERT INTO obs_quality_signal (company_id, id, trace_id, task_id, type, signal_value, source, "
                        + "confidence, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), q.id(), q.traceId(), nn(q.taskId()), q.type().name(), q.value(),
                nn(q.source()), q.confidence(), utc(q.createdAt()));
    }

    private static String json(Map<String, Object> map) {
        try {
            return JSON.writeValueAsString(map == null ? Map.of() : map);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not serialize an observability map", e);
        }
    }

    private static LocalDateTime utc(Instant i) {
        return i == null ? null : LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private static String nn(String s) {
        return s == null ? "" : s;
    }
}
