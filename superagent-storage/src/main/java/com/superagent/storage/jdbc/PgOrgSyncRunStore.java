package com.superagent.storage.jdbc;

import com.superagent.core.org.OrgSyncRun;
import com.superagent.core.org.OrgSyncRunStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

/** Log of directory sync runs ({@code org_sync_run}). */
public class PgOrgSyncRunStore implements OrgSyncRunStore {

    private final JdbcTemplate jdbc;

    public PgOrgSyncRunStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(OrgSyncRun r) {
        jdbc.update("INSERT INTO org_sync_run (company_id, id, provider, started_at, finished_at, status, departments, "
                        + "added, updated, disabled, error) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), r.id(), r.provider(), PgTime.ts(r.startedAt()), PgTime.ts(r.finishedAt()), r.status(),
                r.departments(), r.added(), r.updated(), r.disabled(), r.error());
    }

    @Override
    public List<OrgSyncRun> recent(int limit) {
        return jdbc.query("SELECT * FROM org_sync_run WHERE company_id = ? ORDER BY started_at DESC LIMIT ?",
                (rs, n) -> new OrgSyncRun(rs.getString("id"), rs.getString("provider"),
                        PgTime.instant(rs, "started_at"), PgTime.instant(rs, "finished_at"),
                        rs.getString("status"), rs.getInt("departments"), rs.getInt("added"), rs.getInt("updated"),
                        rs.getInt("disabled"), rs.getString("error")),
                TenantSchema.company(), limit);
    }

}
