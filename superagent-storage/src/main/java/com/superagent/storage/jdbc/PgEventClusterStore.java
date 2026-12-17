package com.superagent.storage.jdbc;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** One row per thing being worked on, unique by its cluster key within the company. */
public class PgEventClusterStore implements EventClusterStore {

    private final JdbcTemplate jdbc;

    public PgEventClusterStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<EventCluster> mapper = (rs, i) -> new EventCluster(
            rs.getString("id"), rs.getString("cluster_key"), rs.getString("scope"), rs.getString("owner"),
            rs.getString("project_id"), rs.getString("title"), rs.getString("summary"),
            EventCluster.State.valueOf(rs.getString("state")), rs.getString("last_message_id"),
            PgTime.instant(rs, "last_activity_at"), PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));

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
        jdbc.update("INSERT INTO event_cluster (company_id, id, cluster_key, scope, owner, project_id, title, summary, "
                        + "state, last_message_id, last_activity_at, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, id) DO UPDATE SET"
                        + " cluster_key = EXCLUDED.cluster_key, scope = EXCLUDED.scope, owner = EXCLUDED.owner,"
                        + " project_id = EXCLUDED.project_id, title = EXCLUDED.title, summary = EXCLUDED.summary,"
                        + " state = EXCLUDED.state, last_message_id = EXCLUDED.last_message_id,"
                        + " last_activity_at = EXCLUDED.last_activity_at, created_at = EXCLUDED.created_at,"
                        + " updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), c.id(), c.clusterKey(), c.scope(), c.owner(), c.projectId(), c.title(),
                c.summary(), c.state().name(), c.lastMessageId(), PgTime.ts(c.lastActivityAt()), PgTime.ts(c.createdAt()),
                PgTime.ts(c.updatedAt()));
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
                + "ORDER BY last_activity_at LIMIT ?", mapper, TenantSchema.company(), PgTime.ts(cutoff), limit);
    }

    @Override
    public List<EventCluster> waitingHumanBefore(Instant cutoff, int limit) {
        return jdbc.query("SELECT * FROM event_cluster WHERE company_id = ? AND scope = 'user' AND state = 'WAITING_HUMAN' "
                        + "AND last_activity_at < ? ORDER BY last_activity_at LIMIT ?", mapper, TenantSchema.company(),
                PgTime.ts(cutoff), limit);
    }

    @Override
    public boolean delete(String id) {
        return jdbc.update("DELETE FROM event_cluster WHERE company_id = ? AND id = ?",
                TenantSchema.company(), id) > 0;
    }


}
