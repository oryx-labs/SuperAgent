package com.superagent.storage.jdbc;

import com.superagent.core.usage.UsageRecord;
import com.superagent.core.usage.UsageStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Token usage: a row per model call. Stored in PostgreSQL like the rest of the business data, or — when the
 * deployment opts into ClickHouse for analytics — in ClickHouse, a {@code MergeTree} that may replay duplicates, so
 * reads keep one row per (company, id).
 */
public class JdbcUsageStore implements UsageStore {

    static final String CLICKHOUSE_DDL = """
            CREATE TABLE IF NOT EXISTS token_usage (
              company_id String, id String, at DateTime64(3, 'UTC'), user_name Nullable(String), source String, agent_id Nullable(String),
              task_id Nullable(String), session_id Nullable(String), run_id Nullable(String), cli Nullable(String), model Nullable(String),
              input_tokens Int64, cache_read Int64, cache_write Int64, cache_write_1h Int64, output_tokens Int64,
              reasoning Int64, context_tokens Nullable(Int64), cost_usd Nullable(Float64), cli_cost_usd Nullable(Float64),
              message_id Nullable(String), project_id Nullable(String), step Nullable(String), requests Nullable(Int32),
              tool_calls Nullable(Int32), duration_ms Nullable(Int64), outcome Nullable(String), account Nullable(String),
              credits Nullable(Float64)
            ) ENGINE = MergeTree ORDER BY (company_id, at, id)
            """;

    private static final String COLUMNS = "id, at, user_name, source, agent_id, task_id, session_id, cli, model, input_tokens, "
            + "cache_read, cache_write, cache_write_1h, output_tokens, reasoning, context_tokens, cost_usd, cli_cost_usd, "
            + "message_id, project_id, step, requests, tool_calls, duration_ms, outcome, run_id, account, credits";

    private final JdbcTemplate jdbc;
    private final boolean clickHouse;

    private final RowMapper<UsageRecord> mapper = (rs, i) -> new UsageRecord(rs.getString(1),
            readTime(rs, "at"), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
            rs.getString(7), rs.getString(8), rs.getString(9), rs.getLong(10), rs.getLong(11), rs.getLong(12),
            rs.getLong(13), rs.getLong(14), rs.getLong(15), rs.getLong(16), (Double) rs.getObject(17, Double.class),
            (Double) rs.getObject(18, Double.class), rs.getString(19), rs.getString(20), rs.getString(21), rs.getInt(22),
            rs.getInt(23), rs.getLong(24), rs.getString(25), rs.getString(26), rs.getString(27),
            (Double) rs.getObject(28, Double.class));

    /** {@code ddl} is the ClickHouse table: given, this store writes there; null, it writes the PostgreSQL table. */
    public JdbcUsageStore(JdbcTemplate jdbc, String ddl) {
        this.jdbc = jdbc;
        this.clickHouse = ddl != null && !ddl.isBlank();
        if (clickHouse) {
            jdbc.execute(ddl);
            ensureClickHouseColumn("context_tokens", "Nullable(Int64)");
            ensureClickHouseColumn("message_id", "Nullable(String)");
            ensureClickHouseColumn("project_id", "Nullable(String)");
            ensureClickHouseColumn("step", "Nullable(String)");
            ensureClickHouseColumn("requests", "Nullable(Int32)");
            ensureClickHouseColumn("tool_calls", "Nullable(Int32)");
            ensureClickHouseColumn("duration_ms", "Nullable(Int64)");
            ensureClickHouseColumn("outcome", "Nullable(String)");
            ensureClickHouseColumn("run_id", "Nullable(String)");
            ensureClickHouseColumn("account", "Nullable(String)");
            ensureClickHouseColumn("credits", "Nullable(Float64)");
        }
    }

    private void ensureClickHouseColumn(String column, String type) {
        if (clickHouseColumnPresent(column)) {
            return;
        }
        jdbc.execute("ALTER TABLE token_usage ADD COLUMN IF NOT EXISTS " + column + " " + type);
    }

    /** {@code true} when {@code system.columns} says the column is there. */
    private boolean clickHouseColumnPresent(String column) {
        Integer present = jdbc.queryForObject(
                "SELECT count() FROM system.columns WHERE database = currentDatabase() "
                        + "AND table = 'token_usage' AND name = ?",
                Integer.class, column);
        return present != null && present > 0;
    }

    @Override
    public void save(UsageRecord r) {
        jdbc.update("INSERT INTO token_usage (company_id, " + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, "
                        + "?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), r.id(), timeParam(r.at()), r.user(), r.source(), r.agentId(), r.taskId(),
                r.sessionId(), r.cli(), r.model(), r.input(), r.cacheRead(), r.cacheWrite(), r.cacheWrite1h(), r.output(),
                r.reasoning(), r.contextTokens(), r.costUsd(), r.cliCostUsd(), r.messageId(), r.projectId(), r.step(),
                r.requests(), r.toolCalls(), r.durationMs(), r.outcome(), r.runId(), r.account(), r.credits());
    }

    /** Reads keep one row per (company_id, id): ClickHouse may have appended duplicates on replay. */
    private static String dedupedSelect(String whereAndOrder) {
        return "SELECT " + COLUMNS + " FROM ("
                + "SELECT " + COLUMNS + ", ROW_NUMBER() OVER (PARTITION BY company_id, id ORDER BY at DESC) AS _rn "
                + "FROM token_usage WHERE company_id = ? " + whereAndOrder
                + ") _u WHERE _rn = 1";
    }

    @Override
    public void correct(UsageRecord r) {
        // ClickHouse rewrites rows with a mutation; one-off repairs only, so the cost doesn't matter.
        String set = " input_tokens = ?, cache_read = ?, cache_write = ?, cache_write_1h = ?, output_tokens = ?, reasoning = ?, "
                + "cost_usd = ?, cli_cost_usd = ? WHERE company_id = ? AND id = ?";
        jdbc.update((clickHouse ? "ALTER TABLE token_usage UPDATE" : "UPDATE token_usage SET") + set,
                r.input(), r.cacheRead(), r.cacheWrite(), r.cacheWrite1h(), r.output(), r.reasoning(), r.costUsd(),
                r.cliCostUsd(), TenantSchema.company(), r.id());
    }

    @Override
    public List<UsageRecord> forMessages(java.util.Collection<String> messageIds) {
        if (messageIds.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>(List.of(TenantSchema.company()));
        args.addAll(messageIds);
        return jdbc.query(dedupedSelect("AND message_id IN ("
                + String.join(", ", java.util.Collections.nCopies(messageIds.size(), "?")) + ")") + " ORDER BY at",
                mapper, args.toArray());
    }

    @Override
    public UsageRecord latestChatTurn(String sessionId) {
        List<UsageRecord> found = jdbc.query(
                dedupedSelect("AND session_id = ? AND source IN ('chat', 'superagent')")
                        + " ORDER BY at DESC LIMIT 1",
                mapper, TenantSchema.company(), sessionId);
        return found.isEmpty() ? null : found.get(0);
    }

    @Override
    public List<UsageRecord> forTask(String taskId) {
        return jdbc.query(dedupedSelect("AND task_id = ?") + " ORDER BY at", mapper,
                TenantSchema.company(), taskId);
    }

    @Override
    public List<UsageRecord> between(String user, Instant from, Instant to) {
        List<Object> args = new ArrayList<>(List.of(TenantSchema.company(), timeParam(from), timeParam(to)));
        String byUser = "";
        if (user != null) {
            byUser = " AND user_name = ?";
            args.add(user);
        }
        return jdbc.query(
                dedupedSelect("AND at >= ? AND at < ?" + byUser) + " ORDER BY at",
                mapper, args.toArray());
    }

    private Object timeParam(Instant t) {
        return clickHouse
                ? (t == null ? null : LocalDateTime.ofInstant(t, ZoneOffset.UTC))
                : PgTime.ts(t);
    }

    private Instant readTime(ResultSet rs, String column) throws SQLException {
        if (!clickHouse) {
            return PgTime.instant(rs, column);
        }
        LocalDateTime t = rs.getObject(column, LocalDateTime.class);
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }
}
