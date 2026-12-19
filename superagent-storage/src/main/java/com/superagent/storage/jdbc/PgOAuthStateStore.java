package com.superagent.storage.jdbc;

import com.superagent.core.auth.OAuthStateStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.Optional;

/** Handshake states in {@code oauth_state}: a platform table (the callback has no company yet), taken by state. */
public class PgOAuthStateStore implements OAuthStateStore {

    private final JdbcTemplate jdbc;

    public PgOAuthStateStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<State> mapper = (rs, n) -> new State(rs.getString("state"), rs.getString("kind"),
            rs.getString("company_id"), rs.getString("payload"), PgTime.instant(rs, "expires_at"),
            PgTime.instant(rs, "created_at"));

    @Override
    public void save(State s) {
        jdbc.update("INSERT INTO oauth_state (state, kind, company_id, payload, expires_at, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (state) DO UPDATE SET kind = EXCLUDED.kind, "
                        + "company_id = EXCLUDED.company_id, payload = EXCLUDED.payload, "
                        + "expires_at = EXCLUDED.expires_at, created_at = EXCLUDED.created_at",
                s.state(), s.kind(), s.companyId(), s.payload(), PgTime.ts(s.expiresAt()), PgTime.ts(s.createdAt()));
    }

    @Override
    public Optional<State> take(String kind, String state, Instant now) {
        return jdbc.query("DELETE FROM oauth_state WHERE state = ? AND kind = ? AND expires_at > ? "
                        + "RETURNING state, kind, company_id, payload, expires_at, created_at", mapper, state, kind,
                PgTime.ts(now)).stream().findFirst();
    }

    @Override
    public void prune(Instant now) {
        jdbc.update("DELETE FROM oauth_state WHERE expires_at <= ?", PgTime.ts(now));
    }
}
