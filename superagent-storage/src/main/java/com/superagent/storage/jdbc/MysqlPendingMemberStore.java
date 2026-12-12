package com.superagent.storage.jdbc;

import com.superagent.core.org.PendingMember;
import com.superagent.core.org.PendingMemberStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** MySQL people the directory added and nobody has activated yet ({@code org_pending_member}). */
public class MysqlPendingMemberStore implements PendingMemberStore {

    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS org_pending_member (
              company_id          VARCHAR(64)  NOT NULL,
              id                  VARCHAR(64)  NOT NULL,
              provider            VARCHAR(32)  NOT NULL,
              external_id         VARCHAR(190) NOT NULL,
              name                VARCHAR(255) NOT NULL,
              phone               VARCHAR(40),
              title               VARCHAR(255),
              department_ids      TEXT,
              manager_external_id VARCHAR(190),
              added_at            DATETIME(3)  NOT NULL,
              updated_at          DATETIME(3)  NOT NULL,
              PRIMARY KEY (company_id, id),
              UNIQUE KEY uq_org_pending_external (company_id, provider, external_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;

    private final JdbcTemplate jdbc;

    public MysqlPendingMemberStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, DDL);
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
        jdbc.update("DELETE FROM org_pending_member WHERE company_id = ? AND id = ?", company, m.id());
        jdbc.update("INSERT INTO org_pending_member (company_id, id, provider, external_id, name, phone, title, "
                        + "department_ids, manager_external_id, added_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                company, m.id(), m.provider(), m.externalId(), m.name(), m.phone(), m.title(),
                String.join("\n", m.departmentExternalIds() == null ? List.of() : m.departmentExternalIds()),
                m.managerExternalId(), utc(m.addedAt()), utc(m.updatedAt()));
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
                rs.getString("manager_external_id"), instant(rs, "added_at"), instant(rs, "updated_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime ldt = rs.getObject(column, LocalDateTime.class);
        return ldt == null ? null : ldt.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
