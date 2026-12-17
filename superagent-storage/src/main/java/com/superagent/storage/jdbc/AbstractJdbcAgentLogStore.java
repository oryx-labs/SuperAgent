package com.superagent.storage.jdbc;

import com.superagent.core.agent.AgentLogEntry;
import com.superagent.core.agent.AgentLogStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;

/**
 * {@link AgentLogStore} shared by PostgreSQL and ClickHouse. They differ in how rows are deleted, how times go in and
 * out, and who makes the table (Flyway for PostgreSQL, the store itself for ClickHouse). The per-agent cap is enforced
 * by finding the timestamp of each over-full agent's oldest kept line and deleting what's older.
 */
abstract class AbstractJdbcAgentLogStore implements AgentLogStore {

    protected final JdbcTemplate jdbc;

    protected AbstractJdbcAgentLogStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Deletes rows matching {@code where} (PostgreSQL DELETE vs ClickHouse ALTER ... DELETE). */
    protected abstract void deleteWhere(String where, Object... args);

    /** An instant as a query parameter for {@code at_time}. */
    protected abstract Object timeParam(Instant instant);

    /** {@code at_time} (or another time column) read back as an instant. */
    protected abstract Instant readTime(ResultSet rs, String column) throws SQLException;

    private void deleteInCompany(String where, Object... args) {
        Object[] scoped = new Object[args.length + 1];
        scoped[0] = TenantSchema.company();
        System.arraycopy(args, 0, scoped, 1, args.length);
        deleteWhere("company_id = ? AND " + where, scoped);
    }

    private final RowMapper<AgentLogEntry> mapper = (rs, n) -> new AgentLogEntry(
            rs.getString("id"),
            rs.getString("agent_id"),
            rs.getString("owner"),
            readTime(rs, "at_time"),
            rs.getString("level"),
            rs.getString("category"),
            rs.getString("summary"),
            emptyToNull(rs.getString("detail")));

    @Override
    public void append(AgentLogEntry e) {
        jdbc.update("INSERT INTO agent_log (company_id, id, agent_id, owner, at_time, level, category, summary, detail) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), e.id(), e.agentId(), e.owner() == null ? "" : e.owner(), timeParam(e.at()), e.level(), e.category(),
                e.summary(), e.detail() == null ? "" : e.detail());
    }

    @Override
    public List<AgentLogEntry> list(String agentId, String category, int limit) {
        if (category == null || category.isBlank()) {
            return jdbc.query("SELECT * FROM agent_log WHERE company_id = ? AND agent_id = ? ORDER BY at_time DESC LIMIT ?",
                    mapper, TenantSchema.company(), agentId, limit);
        }
        return jdbc.query("SELECT * FROM agent_log WHERE company_id = ? AND agent_id = ? AND category = ? ORDER BY at_time DESC LIMIT ?",
                mapper, TenantSchema.company(), agentId, category, limit);
    }

    @Override
    public void prune(Instant before, int keepPerAgent) {
        String company = TenantSchema.company();
        deleteInCompany("at_time < ?", timeParam(before));
        List<String> overFull = jdbc.queryForList(
                "SELECT agent_id FROM agent_log WHERE company_id = ? GROUP BY agent_id HAVING COUNT(*) > ?", String.class,
                company, keepPerAgent);
        for (String agentId : overFull) {
            List<Instant> cutoff = jdbc.query(
                    "SELECT at_time FROM agent_log WHERE company_id = ? AND agent_id = ? ORDER BY at_time DESC LIMIT 1 OFFSET ?",
                    (rs, n) -> readTime(rs, "at_time"), company, agentId, keepPerAgent - 1);
            if (!cutoff.isEmpty()) {
                deleteInCompany("agent_id = ? AND at_time < ?", agentId, timeParam(cutoff.get(0)));
            }
        }
    }

    @Override
    public void deleteAgent(String agentId) {
        deleteInCompany("agent_id = ?", agentId);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
