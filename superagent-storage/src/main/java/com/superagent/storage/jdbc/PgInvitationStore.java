package com.superagent.storage.jdbc;

import com.superagent.core.invitation.Invitation;
import com.superagent.core.invitation.InvitationStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** invitations ({@code invitation}): a hashed one-time token and the account it will make. */
public class PgInvitationStore implements InvitationStore {

    private final RowMapper<Invitation> mapper = (rs, n) -> new Invitation(
            rs.getString("id"), rs.getString("token_hash"), rs.getString("username"),
            rs.getString("display_name"), rs.getString("phone"), roles(rs.getString("roles")),
            rs.getString("created_by"), PgTime.instant(rs, "created_at"), PgTime.instant(rs, "expires_at"),
            PgTime.instant(rs, "accepted_at"), rs.getString("accepted_by"));

    private final JdbcTemplate jdbc;

    public PgInvitationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Invitation save(Invitation i) {
        String company = TenantSchema.company();
        int updated = jdbc.update("UPDATE invitation SET username = ?, display_name = ?, phone = ?, roles = ?,"
                        + " expires_at = ?, accepted_at = ?, accepted_by = ? WHERE company_id = ? AND id = ?",
                i.username(), i.displayName(), i.phone(), String.join(",", i.roles()), PgTime.ts(i.expiresAt()),
                PgTime.ts(i.acceptedAt()), i.acceptedBy(), company, i.id());
        if (updated == 0) {
            jdbc.update("INSERT INTO invitation (company_id, id, token_hash, username, display_name, phone, roles,"
                            + " created_by, created_at, expires_at, accepted_at, accepted_by)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    company, i.id(), i.tokenHash(), i.username(), i.displayName(), i.phone(),
                    String.join(",", i.roles()), i.createdBy(), PgTime.ts(i.createdAt()), PgTime.ts(i.expiresAt()),
                    PgTime.ts(i.acceptedAt()), i.acceptedBy());
        }
        return i;
    }

    @Override
    public Optional<Invitation> find(String id) {
        return jdbc.query("SELECT * FROM invitation WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    // Deliberately across companies: the link is opened before anyone has signed in to a company.
    @Override
    public Optional<CompanyInvitation> findByHashGlobal(String tokenHash) {
        return jdbc.query("SELECT * FROM invitation WHERE token_hash = ?",
                (rs, n) -> new CompanyInvitation(rs.getString("company_id"), mapper.mapRow(rs, n)), tokenHash)
                .stream().findFirst();
    }

    @Override
    public List<Invitation> listOpen(Instant now) {
        return jdbc.query("SELECT * FROM invitation WHERE company_id = ? AND accepted_at IS NULL AND expires_at > ?"
                + " ORDER BY created_at DESC", mapper, TenantSchema.company(), PgTime.ts(now));
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM invitation WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    private static List<String> roles(String csv) {
        return csv == null || csv.isBlank() ? List.of()
                : Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

}
