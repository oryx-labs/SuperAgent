package com.superagent.storage.jdbc;

import com.superagent.core.org.OrgSyncRun;
import com.superagent.core.org.OrgSyncRunStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** MySQL log of directory sync runs ({@code org_sync_run}). */
public class MysqlOrgSyncRunStore implements OrgSyncRunStore {

    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS org_sync_run (
              company_id  VARCHAR(64) NOT NULL,
              id          VARCHAR(64) NOT NULL,
              provider    VARCHAR(32) NOT NULL,
              started_at  DATETIME(3) NOT NULL,
              finished_at DATETIME(3) NOT NULL,
              status      VARCHAR(16) NOT NULL,
              departments INT         NOT NULL DEFAULT 0,
              added       INT         NOT NULL DEFAULT 0,
              updated     INT         NOT NULL DEFAULT 0,
              disabled    INT         NOT NULL DEFAULT 0,
              error       TEXT,
              PRIMARY KEY (company_id, id),
              KEY idx_org_sync_run_started (company_id, started_at)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;

    private final JdbcTemplate jdbc;

    public MysqlOrgSyncRunStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, DDL);
    }

    @Override
    public void save(OrgSyncRun r) {
        jdbc.update("INSERT INTO org_sync_run (company_id, id, provider, started_at, finished_at, status, departments, "
                        + "added, updated, disabled, error) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), r.id(), r.provider(), utc(r.startedAt()), utc(r.finishedAt()), r.status(),
                r.departments(), r.added(), r.updated(), r.disabled(), r.error());
    }

    @Override
    public List<OrgSyncRun> recent(int limit) {
        return jdbc.query("SELECT * FROM org_sync_run WHERE company_id = ? ORDER BY started_at DESC LIMIT ?",
                (rs, n) -> new OrgSyncRun(rs.getString("id"), rs.getString("provider"),
                        rs.getObject("started_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        rs.getObject("finished_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        rs.getString("status"), rs.getInt("departments"), rs.getInt("added"), rs.getInt("updated"),
                        rs.getInt("disabled"), rs.getString("error")),
                TenantSchema.company(), limit);
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
