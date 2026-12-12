package com.superagent.storage.jdbc;

import com.superagent.core.org.OrgSyncConflict;
import com.superagent.core.org.OrgSyncConflictStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/** MySQL directory-sync conflicts ({@code org_sync_conflict}); open ones are what the organisation page shows. */
public class MysqlOrgSyncConflictStore implements OrgSyncConflictStore {

    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS org_sync_conflict (
              company_id   VARCHAR(64)  NOT NULL,
              id           VARCHAR(64)  NOT NULL,
              provider     VARCHAR(32)  NOT NULL,
              type         VARCHAR(32)  NOT NULL,
              external_id  VARCHAR(190),
              name         VARCHAR(255),
              detail       VARCHAR(1024),
              status       VARCHAR(16)  NOT NULL,
              resolution   VARCHAR(32),
              resolved_by  VARCHAR(64),
              created_at   DATETIME(3)  NOT NULL,
              updated_at   DATETIME(3)  NOT NULL,
              PRIMARY KEY (company_id, id),
              KEY idx_org_sync_conflict_open (company_id, provider, status)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;

    private final JdbcTemplate jdbc;

    public MysqlOrgSyncConflictStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, DDL);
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
        jdbc.update("DELETE FROM org_sync_conflict WHERE company_id = ? AND id = ?", company, c.id());
        jdbc.update("INSERT INTO org_sync_conflict (company_id, id, provider, type, external_id, name, detail, status, "
                        + "resolution, resolved_by, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                company, c.id(), c.provider(), c.type(), c.externalId(), c.name(), c.detail(), c.status(),
                c.resolution(), c.resolvedBy(), utc(c.createdAt()), utc(c.updatedAt()));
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
                rs.getString("resolution"), rs.getString("resolved_by"), instant(rs, "created_at"),
                instant(rs, "updated_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime ldt = rs.getObject(column, LocalDateTime.class);
        return ldt == null ? null : ldt.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
