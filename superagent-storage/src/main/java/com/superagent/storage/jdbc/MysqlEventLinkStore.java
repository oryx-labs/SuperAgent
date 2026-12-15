package com.superagent.storage.jdbc;

import com.superagent.core.inbox.EventLinkStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** MySQL: what a cluster is made of; the primary key makes a repeated link a no-op. */
public class MysqlEventLinkStore implements EventLinkStore {

    private final JdbcTemplate jdbc;

    public MysqlEventLinkStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS event_link (
                  company_id VARCHAR(64)  NOT NULL,
                  cluster_id VARCHAR(64)  NOT NULL,
                  link_type  VARCHAR(32)  NOT NULL,
                  target     VARCHAR(128) NOT NULL,
                  created_at DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, cluster_id, link_type, target)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
    }

    @Override
    public boolean link(String clusterId, String linkType, String target) {
        return jdbc.update("INSERT IGNORE INTO event_link (company_id, cluster_id, link_type, target, created_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                TenantSchema.company(), clusterId, linkType, target, utc(Instant.now())) > 0;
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
    public int deleteByCluster(String clusterId) {
        return jdbc.update("DELETE FROM event_link WHERE company_id = ? AND cluster_id = ?",
                TenantSchema.company(), clusterId);
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
