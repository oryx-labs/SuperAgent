package com.superagent.storage.jdbc;

import com.superagent.core.gateway.GatewayReportMode;
import com.superagent.core.usage.UsageAggregateQuery;
import com.superagent.core.usage.UsageBucket;
import com.superagent.core.usage.UsageGroup;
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
    public List<UsageRecord> forRun(String runId) {
        return jdbc.query(dedupedSelect("AND run_id = ?") + " ORDER BY at", mapper,
                TenantSchema.company(), runId);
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


    /**
     * Adds the usage up in SQL: one row per combination of the requested groups and model. The report-mode dedupe
     * ({@code UsageRows.reportRows}) runs here too: duplicate ids keep the latest row, and in GATEWAY_PRIMARY a run
     * the gateway settled is read from its gateway row only.
     */
    @Override
    public List<UsageBucket> aggregate(UsageAggregateQuery q) {
        List<Object> selectArgs = new ArrayList<>();
        List<Object> whereArgs = new ArrayList<>();
        StringBuilder inner = new StringBuilder("SELECT *, ROW_NUMBER() OVER (PARTITION BY company_id, id ORDER BY at DESC) AS _rn, ")
                .append("MAX(CASE WHEN source = 'gateway' AND run_id IS NOT NULL AND run_id <> '' THEN 1 ELSE 0 END) ")
                .append("OVER (PARTITION BY company_id, run_id) AS _settled FROM token_usage ")
                .append("WHERE company_id = ? AND at >= ? AND at < ?");
        whereArgs.add(TenantSchema.company());
        whereArgs.add(timeParam(q.from()));
        whereArgs.add(timeParam(q.to()));
        if (q.users() != null) {
            if (q.users().isEmpty()) {
                return List.of();
            }
            inner.append(" AND user_name IN (").append("?,".repeat(q.users().size()), 0, q.users().size() * 2 - 1).append(")");
            whereArgs.addAll(q.users());
        }
        addFilter(inner, whereArgs, "agent_id", q.agentId(), true);
        addFilter(inner, whereArgs, "project_id", q.projectId(), true);
        addFilter(inner, whereArgs, "task_id", q.taskId(), true);
        addFilter(inner, whereArgs, "model", q.model(), true);
        addFilter(inner, whereArgs, "source", q.source(), false);

        StringBuilder sql = new StringBuilder("SELECT ");
        List<String> groupBy = new ArrayList<>();
        sql.append(dim(UsageGroup.DAY, "day", q, selectArgs)).append(", ")
                .append(dim(UsageGroup.HOUR, "hour", q, selectArgs)).append(", ")
                .append(dim(UsageGroup.USER, "user_name", q, selectArgs)).append(", ")
                .append(dim(UsageGroup.AGENT, "agent_id", q, selectArgs)).append(", ")
                .append(dim(UsageGroup.PROJECT, "project_id", q, selectArgs)).append(", ")
                .append(dim(UsageGroup.TASK, "task_id", q, selectArgs)).append(", ")
                .append("t.model AS model, ")
                .append(dim(UsageGroup.SOURCE, "source", q, selectArgs)).append(", ")
                .append(dim(UsageGroup.STEP, "step", q, selectArgs)).append(", ")
                .append("SUM(t.input_tokens) AS input_tokens, SUM(t.cache_read) AS cache_read, ")
                .append("SUM(t.cache_write) AS cache_write, SUM(t.cache_write_1h) AS cache_write_1h, ")
                .append("SUM(t.output_tokens) AS output_tokens, SUM(t.reasoning) AS reasoning, ")
                .append("COUNT(*) AS runs, COUNT(t.cost_usd) AS priced, COALESCE(SUM(t.cost_usd), 0) AS cost_sum, ")
                .append(clickHouse
                        ? "uniqExactIf(t.message_id, t.source = 'chat' AND t.message_id IS NOT NULL) AS chat_replies, "
                        : "COUNT(DISTINCT CASE WHEN t.source = 'chat' AND t.message_id IS NOT NULL THEN t.message_id END) AS chat_replies, ")
                .append("MAX(t.at) AS last_at ")
                .append("FROM (").append(inner).append(") t WHERE t._rn = 1 ");
        if (q.mode() == GatewayReportMode.GATEWAY_PRIMARY) {
            sql.append("AND ((t.source = 'gateway' AND t.run_id IS NOT NULL AND t.run_id <> '') ")
                    .append("OR (t.source <> 'gateway' AND (t.run_id IS NULL OR t.run_id = '' OR t._settled = 0))) ");
        } else {
            sql.append("AND t.source <> 'gateway' ");
        }
        for (UsageGroup g : new UsageGroup[]{UsageGroup.DAY, UsageGroup.HOUR, UsageGroup.USER,
                UsageGroup.AGENT, UsageGroup.PROJECT, UsageGroup.TASK, UsageGroup.SOURCE, UsageGroup.STEP}) {
            if (q.grouped(g)) {
                groupBy.add(alias(g));
            }
        }
        groupBy.add("model");
        sql.append("GROUP BY ").append(String.join(", ", groupBy));
        List<Object> args = new ArrayList<>(selectArgs);
        args.addAll(whereArgs);
        return jdbc.query(sql.toString(), (rs, i) -> new UsageBucket(
                rs.getString("day"), rs.getString("hour"), rs.getString("user_name"), rs.getString("agent_id"),
                rs.getString("project_id"), rs.getString("task_id"), rs.getString("model"), rs.getString("source"),
                rs.getString("step"), rs.getLong("input_tokens"), rs.getLong("cache_read"), rs.getLong("cache_write"),
                rs.getLong("cache_write_1h"), rs.getLong("output_tokens"), rs.getLong("reasoning"),
                rs.getInt("runs"), rs.getInt("priced"), rs.getInt("priced") == 0 ? null : rs.getDouble("cost_sum"),
                rs.getLong("chat_replies"), readTime(rs, "last_at")), args.toArray());
    }

    private static String alias(UsageGroup group) {
        return switch (group) {
            case DAY -> "day";
            case HOUR -> "hour";
            case USER -> "user_name";
            case AGENT -> "agent_id";
            case PROJECT -> "project_id";
            case TASK -> "task_id";
            case MODEL -> "model";
            case SOURCE -> "source";
            case STEP -> "step";
        };
    }

    /** One selected dimension: its expression in this store's SQL, or a typed NULL when not grouped on. */
    private String dim(UsageGroup group, String column, UsageAggregateQuery q, List<Object> args) {
        if (!q.grouped(group)) {
            return clickHouse ? "CAST(NULL AS Nullable(String)) AS " + alias(group) : "NULL AS " + alias(group);
        }
        if (group == UsageGroup.DAY) {
            if (clickHouse) {
                args.add(q.zone().getId());
                return "formatDateTime(toTimeZone(t.at, ?), '%Y-%m-%d') AS day";
            }
            args.add(q.zone().getId());
            return "to_char(timezone(?, t.at), 'YYYY-MM-DD') AS day";
        }
        if (group == UsageGroup.HOUR) {
            if (clickHouse) {
                args.add(q.zone().getId());
                return "formatDateTime(toTimeZone(t.at, ?), '%Y-%m-%d %H:00') AS hour";
            }
            args.add(q.zone().getId());
            return "to_char(timezone(?, t.at), 'YYYY-MM-DD HH24:00') AS hour";
        }
        return "t." + column + " AS " + alias(group);
    }

    private static void addFilter(StringBuilder where, List<Object> args, String column, String value, boolean nullForEmpty) {
        if (value == null) {
            return;
        }
        if (nullForEmpty && value.isEmpty()) {
            where.append(" AND ").append(column).append(" IS NULL");
            return;
        }
        where.append(" AND ").append(column).append(" = ?");
        args.add(value);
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
