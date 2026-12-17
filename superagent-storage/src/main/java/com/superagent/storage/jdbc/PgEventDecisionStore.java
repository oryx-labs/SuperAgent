package com.superagent.storage.jdbc;

import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;

/** The append-only judgement log, one row per stage/action a cluster went through. */
public class PgEventDecisionStore implements EventDecisionStore {

    private final JdbcTemplate jdbc;

    public PgEventDecisionStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<EventDecision> mapper = (rs, i) -> new EventDecision(
            rs.getString("id"), rs.getString("cluster_id"), rs.getString("stage"), rs.getString("action"),
            rs.getDouble("confidence"), rs.getString("reason"), rs.getString("decided_by"),
            PgTime.instant(rs, "created_at"));

    @Override
    public void add(EventDecision d) {
        jdbc.update("INSERT INTO event_decision (company_id, id, cluster_id, stage, action, confidence, reason, "
                        + "decided_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), d.id(), d.clusterId(), d.stage(), d.action(), d.confidence(), d.reason(),
                d.by(), PgTime.ts(d.createdAt()));
    }

    @Override
    public List<EventDecision> byCluster(String clusterId, int limit) {
        return jdbc.query("SELECT * FROM event_decision WHERE company_id = ? AND cluster_id = ? "
                + "ORDER BY created_at LIMIT ?", mapper, TenantSchema.company(), clusterId, limit);
    }

    @Override
    public int deleteByCluster(String clusterId) {
        return jdbc.update("DELETE FROM event_decision WHERE company_id = ? AND cluster_id = ?",
                TenantSchema.company(), clusterId);
    }

    @Override
    public int countSince(Instant since, String by) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM event_decision WHERE company_id = ? "
                + "AND decided_by = ? AND created_at >= ?", Integer.class,
                TenantSchema.company(), by, PgTime.ts(since));
        return count == null ? 0 : count;
    }
}
