package com.superagent.storage.jdbc;

import com.superagent.core.org.OrgSyncConflict;
import com.superagent.core.org.OrgSyncConflictStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Directory-sync conflicts ({@code org_sync_conflict}); open ones are what the organisation page shows. */
public class PgOrgSyncConflictStore implements OrgSyncConflictStore {

    private final JdbcTemplate jdbc;

    public PgOrgSyncConflictStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<OrgSyncConflict> list() {
        return jdbc.query("SELECT * FROM org_sync_conflict WHERE company_id = ? ORDER BY created_at DESC",
                (rs, n) -> row(rs), TenantSchema.company());
    }

    @Override
    public Optional<OrgSyncConflict> find(String id) {
        return jdbc.query("SELECT * FROM org_sync_conflict WHERE company_id = ? AND id = ?",
                (rs, n) -> row(rs), TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<OrgSyncConflict> findOpen(String provider, String type, String externalId) {
        return jdbc.query("SELECT * FROM org_sync_conflict WHERE company_id = ? AND provider = ? AND type = ?"
                        + " AND external_id = ? AND status = ?",
                (rs, n) -> row(rs), TenantSchema.company(), provider, type, externalId, OrgSyncConflict.OPEN)
                .stream().findFirst();
    }

    @Override
    public OrgSyncConflict save(OrgSyncConflict c) {
        String company = TenantSchema.company();
        jdbc.update("""
                INSERT INTO org_sync_conflict (company_id, id, provider, type, external_id, name, detail,
                  status, resolution, resolved_by, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET
                  provider = EXCLUDED.provider, type = EXCLUDED.type, external_id = EXCLUDED.external_id,
                  name = EXCLUDED.name, detail = EXCLUDED.detail, status = EXCLUDED.status,
                  resolution = EXCLUDED.resolution, resolved_by = EXCLUDED.resolved_by,
                  created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at
                """,
                company, c.id(), c.provider(), c.type(), c.externalId(), c.name(), c.detail(), c.status(),
                c.resolution(), c.resolvedBy(), PgTime.ts(c.createdAt()), PgTime.ts(c.updatedAt()));
        return c;
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM org_sync_conflict WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    @Override
    public void deleteOpen(String provider) {
        jdbc.update("DELETE FROM org_sync_conflict WHERE company_id = ? AND provider = ? AND status = ?",
                TenantSchema.company(), provider, OrgSyncConflict.OPEN);
    }

    private static OrgSyncConflict row(ResultSet rs) throws SQLException {
        return new OrgSyncConflict(rs.getString("id"), rs.getString("provider"), rs.getString("type"),
                rs.getString("external_id"), rs.getString("name"), rs.getString("detail"), rs.getString("status"),
                rs.getString("resolution"), rs.getString("resolved_by"), PgTime.instant(rs, "created_at"),
                PgTime.instant(rs, "updated_at"));
    }

}
