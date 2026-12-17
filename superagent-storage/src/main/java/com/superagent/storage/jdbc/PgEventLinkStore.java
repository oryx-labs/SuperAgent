package com.superagent.storage.jdbc;

import com.superagent.core.inbox.EventLinkStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

/** What a cluster is made of; the primary key makes a repeated link a no-op. */
public class PgEventLinkStore implements EventLinkStore {

    private final JdbcTemplate jdbc;

    public PgEventLinkStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean link(String clusterId, String linkType, String target) {
        return jdbc.update("INSERT INTO event_link (company_id, cluster_id, link_type, target, created_at) "
                        + "VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
                TenantSchema.company(), clusterId, linkType, target, PgTime.ts(Instant.now())) > 0;
    }

    @Override
    public boolean unlink(String clusterId, String linkType, String target) {
        return jdbc.update("DELETE FROM event_link WHERE company_id = ? AND cluster_id = ? AND link_type = ? "
                        + "AND target = ?", TenantSchema.company(), clusterId, linkType, target) > 0;
    }

    @Override
    public List<String> targets(String clusterId, String linkType) {
        return jdbc.queryForList("SELECT target FROM event_link WHERE company_id = ? AND cluster_id = ? "
                + "AND link_type = ? ORDER BY created_at", String.class,
                TenantSchema.company(), clusterId, linkType);
    }

    @Override
    public java.util.Optional<String> clusterOf(String linkType, String target) {
        return jdbc.queryForList("SELECT cluster_id FROM event_link WHERE company_id = ? AND link_type = ? "
                        + "AND target = ? ORDER BY created_at LIMIT 1", String.class,
                TenantSchema.company(), linkType, target).stream().findFirst();
    }

    @Override
    public int deleteByCluster(String clusterId) {
        return jdbc.update("DELETE FROM event_link WHERE company_id = ? AND cluster_id = ?",
                TenantSchema.company(), clusterId);
    }
}
