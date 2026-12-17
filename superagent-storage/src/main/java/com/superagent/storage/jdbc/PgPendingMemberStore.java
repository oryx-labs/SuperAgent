package com.superagent.storage.jdbc;

import com.superagent.core.org.PendingMember;
import com.superagent.core.org.PendingMemberStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** People the directory added and nobody has activated yet ({@code org_pending_member}). */
public class PgPendingMemberStore implements PendingMemberStore {

    private final JdbcTemplate jdbc;

    public PgPendingMemberStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<PendingMember> list() {
        return jdbc.query("SELECT * FROM org_pending_member WHERE company_id = ? ORDER BY added_at, name",
                (rs, n) -> member(rs), TenantSchema.company());
    }

    @Override
    public Optional<PendingMember> find(String id) {
        return jdbc.query("SELECT * FROM org_pending_member WHERE company_id = ? AND id = ?",
                (rs, n) -> member(rs), TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<PendingMember> findByExternalId(String provider, String externalId) {
        return jdbc.query("SELECT * FROM org_pending_member WHERE company_id = ? AND provider = ? AND external_id = ?",
                (rs, n) -> member(rs), TenantSchema.company(), provider, externalId).stream().findFirst();
    }

    @Override
    public PendingMember save(PendingMember m) {
        String company = TenantSchema.company();
        jdbc.update("""
                INSERT INTO org_pending_member (company_id, id, provider, external_id, name, phone, title,
                  department_ids, manager_external_id, added_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET
                  provider = EXCLUDED.provider, external_id = EXCLUDED.external_id, name = EXCLUDED.name,
                  phone = EXCLUDED.phone, title = EXCLUDED.title, department_ids = EXCLUDED.department_ids,
                  manager_external_id = EXCLUDED.manager_external_id, added_at = EXCLUDED.added_at,
                  updated_at = EXCLUDED.updated_at
                """,
                company, m.id(), m.provider(), m.externalId(), m.name(), m.phone(), m.title(),
                String.join("\n", m.departmentExternalIds() == null ? List.of() : m.departmentExternalIds()),
                m.managerExternalId(), PgTime.ts(m.addedAt()), PgTime.ts(m.updatedAt()));
        return m;
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM org_pending_member WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    @Override
    public void deleteExceptProvider(String provider) {
        jdbc.update("DELETE FROM org_pending_member WHERE company_id = ? AND provider <> ?",
                TenantSchema.company(), provider == null ? "" : provider);
    }

    private static PendingMember member(ResultSet rs) throws SQLException {
        String departments = rs.getString("department_ids");
        return new PendingMember(rs.getString("id"), rs.getString("provider"), rs.getString("external_id"),
                rs.getString("name"), rs.getString("phone"), rs.getString("title"),
                departments == null || departments.isBlank() ? List.of()
                        : Arrays.stream(departments.split("\n")).filter(s -> !s.isBlank()).toList(),
                rs.getString("manager_external_id"), PgTime.instant(rs, "added_at"), PgTime.instant(rs, "updated_at"));
    }

}
