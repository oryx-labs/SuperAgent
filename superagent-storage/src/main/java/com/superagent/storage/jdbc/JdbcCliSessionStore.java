package com.superagent.storage.jdbc;

import com.superagent.core.chat.CliSessionStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

/** Which CLI session a conversation continues, one row per conversation and CLI ({@code cli_session}). */
public class JdbcCliSessionStore implements CliSessionStore {

    private final JdbcTemplate jdbc;

    public JdbcCliSessionStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<String> find(String sessionId, String cli) {
        return jdbc.query("SELECT cli_session_id FROM cli_session WHERE company_id = ? AND session_id = ? AND cli = ?",
                (rs, n) -> rs.getString(1), TenantSchema.company(), sessionId, cli).stream().findFirst();
    }

    @Override
    public void save(String sessionId, String cli, String cliSessionId) {
        jdbc.update("INSERT INTO cli_session (company_id, session_id, cli, cli_session_id, updated_at) VALUES (?, ?, ?, ?, ?) "
                        + "ON CONFLICT (company_id, session_id, cli) DO UPDATE SET cli_session_id = EXCLUDED.cli_session_id, "
                        + "updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), sessionId, cli, cliSessionId, Timestamp.from(Instant.now()));
    }
}
