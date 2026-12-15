package com.superagent.storage.jdbc;

import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** MySQL: the append-only judgement log, one row per stage/action a cluster went through. */
public class MysqlEventDecisionStore implements EventDecisionStore {

    private final JdbcTemplate jdbc;

    public MysqlEventDecisionStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS event_decision (
                  company_id VARCHAR(64)   NOT NULL,
                  id         VARCHAR(64)   NOT NULL,
                  cluster_id VARCHAR(64)   NOT NULL,
                  stage      VARCHAR(32)   NOT NULL,
                  action     VARCHAR(32)   NOT NULL,
                  confidence DOUBLE        NOT NULL,
                  reason     VARCHAR(1000),
                  decided_by VARCHAR(16)   NOT NULL,
                  created_at DATETIME(3)   NOT NULL,
                  PRIMARY KEY (company_id, id),
                  KEY idx_decision_cluster (company_id, cluster_id, created_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
    }

    private final RowMapper<EventDecision> mapper = (rs, i) -> new EventDecision(
            rs.getString("id"), rs.getString("cluster_id"), rs.getString("stage"), rs.getString("action"),
            rs.getDouble("confidence"), rs.getString("reason"), rs.getString("decided_by"),
            instant(rs, "created_at"));

    @Override
    public void add(EventDecision d) {
        jdbc.update("INSERT INTO event_decision (company_id, id, cluster_id, stage, action, confidence, reason, "
                        + "decided_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), d.id(), d.clusterId(), d.stage(), d.action(), d.confidence(), d.reason(),
                d.by(), utc(d.createdAt()));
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

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        LocalDateTime at = rs.getObject(column, LocalDateTime.class);
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
