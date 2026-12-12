package com.superagent.storage.jdbc;

import com.superagent.core.invitation.Invitation;
import com.superagent.core.invitation.InvitationStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** MySQL invitations ({@code invitation}): a hashed one-time token and the account it will make. */
public class MysqlInvitationStore implements InvitationStore {

    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS invitation (
              company_id   VARCHAR(64)  NOT NULL,
              id           VARCHAR(64)  NOT NULL,
              token_hash   VARCHAR(64)  NOT NULL,
              username     VARCHAR(190) NOT NULL,
              display_name VARCHAR(255),
              phone        VARCHAR(32),
              roles        VARCHAR(512),
              created_by   VARCHAR(64),
              created_at   DATETIME(3)  NOT NULL,
              expires_at   DATETIME(3)  NOT NULL,
              accepted_at  DATETIME(3),
              accepted_by  VARCHAR(64),
              PRIMARY KEY (company_id, id),
              UNIQUE KEY uq_invitation_hash (token_hash)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;

    private final RowMapper<Invitation> mapper = (rs, n) -> new Invitation(
            rs.getString("id"), rs.getString("token_hash"), rs.getString("username"),
            rs.getString("display_name"), rs.getString("phone"), roles(rs.getString("roles")),
            rs.getString("created_by"), instant(rs, "created_at"), instant(rs, "expires_at"),
            instant(rs, "accepted_at"), rs.getString("accepted_by"));

    private final JdbcTemplate jdbc;

    public MysqlInvitationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, DDL);
    }

    @Override
    public Invitation save(Invitation i) {
        String company = TenantSchema.company();
        int updated = jdbc.update("UPDATE invitation SET username = ?, display_name = ?, phone = ?, roles = ?,"
                        + " expires_at = ?, accepted_at = ?, accepted_by = ? WHERE company_id = ? AND id = ?",
                i.username(), i.displayName(), i.phone(), String.join(",", i.roles()), utc(i.expiresAt()),
                utc(i.acceptedAt()), i.acceptedBy(), company, i.id());
        if (updated == 0) {
            jdbc.update("INSERT INTO invitation (company_id, id, token_hash, username, display_name, phone, roles,"
                            + " created_by, created_at, expires_at, accepted_at, accepted_by)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    company, i.id(), i.tokenHash(), i.username(), i.displayName(), i.phone(),
                    String.join(",", i.roles()), i.createdBy(), utc(i.createdAt()), utc(i.expiresAt()),
                    utc(i.acceptedAt()), i.acceptedBy());
        }
        return i;
    }

    @Override
    public Optional<Invitation> find(String id) {
        return jdbc.query("SELECT * FROM invitation WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<CompanyInvitation> findByHashGlobal(String tokenHash) {
        return jdbc.query("SELECT * FROM invitation WHERE token_hash = ?", mapper, tokenHash).stream()
                .findFirst()
                .map(i -> new CompanyInvitation(companyOf(i.id()), i));
    }

    @Override
    public List<Invitation> listOpen(Instant now) {
        return jdbc.query("SELECT * FROM invitation WHERE company_id = ? AND accepted_at IS NULL AND expires_at > ?"
                + " ORDER BY created_at DESC", mapper, TenantSchema.company(), utc(now));
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM invitation WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    private String companyOf(String id) {
        return jdbc.query("SELECT company_id FROM invitation WHERE id = ?",
                (rs, n) -> rs.getString("company_id"), id).stream().findFirst().orElse("");
    }

    private static List<String> roles(String csv) {
        return csv == null || csv.isBlank() ? List.of()
                : Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime ldt = rs.getObject(column, LocalDateTime.class);
        return ldt == null ? null : ldt.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
