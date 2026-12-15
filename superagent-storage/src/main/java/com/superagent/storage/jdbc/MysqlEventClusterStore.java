package com.superagent.storage.jdbc;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/** MySQL: one row per thing being worked on, unique by its cluster key within the company. */
public class MysqlEventClusterStore implements EventClusterStore {

    private final JdbcTemplate jdbc;

    public MysqlEventClusterStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS event_cluster (
                  company_id       VARCHAR(64)  NOT NULL,
                  id               VARCHAR(64)  NOT NULL,
                  cluster_key      VARCHAR(512) NOT NULL,
                  scope            VARCHAR(16)  NOT NULL,
                  owner            VARCHAR(128) NOT NULL,
                  project_id       VARCHAR(64),
                  title            VARCHAR(512),
                  summary          TEXT,
                  state            VARCHAR(24)  NOT NULL,
                  last_message_id  VARCHAR(64),
                  last_activity_at DATETIME(3)  NOT NULL,
                  created_at       DATETIME(3)  NOT NULL,
                  updated_at       DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, id),
                  UNIQUE KEY uk_cluster_key (company_id, cluster_key),
                  KEY idx_cluster_owner (company_id, owner, last_activity_at),
                  KEY idx_cluster_project (company_id, project_id, last_activity_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
    }

    private final RowMapper<EventCluster> mapper = (rs, i) -> new EventCluster(
            rs.getString("id"), rs.getString("cluster_key"), rs.getString("scope"), rs.getString("owner"),
            rs.getString("project_id"), rs.getString("title"), rs.getString("summary"),
            EventCluster.State.valueOf(rs.getString("state")), rs.getString("last_message_id"),
            instant(rs, "last_activity_at"), instant(rs, "created_at"), instant(rs, "updated_at"));

    @Override
    public Optional<EventCluster> find(String clusterKey) {
        return jdbc.query("SELECT * FROM event_cluster WHERE company_id = ? AND cluster_key = ?", mapper,
                TenantSchema.company(), clusterKey).stream().findFirst();
    }

    @Override
    public Optional<EventCluster> findById(String id) {
        return jdbc.query("SELECT * FROM event_cluster WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public EventCluster save(EventCluster c) {
        jdbc.update("REPLACE INTO event_cluster (company_id, id, cluster_key, scope, owner, project_id, title, summary, "
                        + "state, last_message_id, last_activity_at, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), c.id(), c.clusterKey(), c.scope(), c.owner(), c.projectId(), c.title(),
                c.summary(), c.state().name(), c.lastMessageId(), utc(c.lastActivityAt()), utc(c.createdAt()),
                utc(c.updatedAt()));
        return c;
    }

    @Override
    public List<EventCluster> byOwner(String owner, int limit) {
        return jdbc.query("SELECT * FROM event_cluster WHERE company_id = ? AND scope = 'user' AND owner = ? "
                + "ORDER BY last_activity_at DESC LIMIT ?", mapper, TenantSchema.company(), owner, limit);
    }

    @Override
    public List<EventCluster> byProject(String projectId, int limit) {
        return jdbc.query("SELECT * FROM event_cluster WHERE company_id = ? AND scope = 'project' AND project_id = ? "
                + "ORDER BY last_activity_at DESC LIMIT ?", mapper, TenantSchema.company(), projectId, limit);
    }

    @Override
    public List<EventCluster> oldBefore(Instant cutoff, int limit) {
        return jdbc.query("SELECT * FROM event_cluster WHERE company_id = ? AND last_activity_at < ? "
                + "ORDER BY last_activity_at LIMIT ?", mapper, TenantSchema.company(), utc(cutoff), limit);
    }

    @Override
    public List<EventCluster> waitingHumanBefore(Instant cutoff, int limit) {
        return jdbc.query("SELECT * FROM event_cluster WHERE company_id = ? AND scope = 'user' AND state = 'WAITING_HUMAN' "
                        + "AND last_activity_at < ? ORDER BY last_activity_at LIMIT ?", mapper, TenantSchema.company(),
                utc(cutoff), limit);
    }

    @Override
    public boolean delete(String id) {
        return jdbc.update("DELETE FROM event_cluster WHERE company_id = ? AND id = ?",
                TenantSchema.company(), id) > 0;
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        LocalDateTime at = rs.getObject(column, LocalDateTime.class);
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
