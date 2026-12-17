package com.superagent.storage.jdbc;

import com.superagent.core.notify.InboundToken;
import com.superagent.core.notify.InboundTokenStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Push addresses for inbound alerts. Platform data: no company policy, the token itself names the company. */
public class JdbcInboundTokenStore implements InboundTokenStore {

    private static final String SELECT = "SELECT id, company_id, name, token_hash, disabled, created_by, created_at, "
            + "last_used_at FROM notification_inbound_token";

    private final JdbcTemplate jdbc;

    public JdbcInboundTokenStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<InboundToken> mapper = (rs, i) -> new InboundToken(rs.getString("id"),
            rs.getString("company_id"), rs.getString("name"), rs.getString("token_hash"), rs.getBoolean("disabled"),
            rs.getString("created_by"), PgTime.instant(rs, "created_at"), PgTime.instant(rs, "last_used_at"));

    @Override
    public void create(InboundToken t) {
        jdbc.update("INSERT INTO notification_inbound_token (id, company_id, name, token_hash, disabled, created_by, "
                        + "created_at, last_used_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                t.id(), t.companyId(), t.name(), t.tokenHash(), t.disabled(), t.createdBy(),
                PgTime.ts(t.createdAt()), PgTime.ts(t.lastUsedAt()));
    }

    @Override
    public Optional<InboundToken> find(String id) {
        return jdbc.query(SELECT + " WHERE id = ?", mapper, id).stream().findFirst();
    }

    @Override
    public Optional<InboundToken> byHash(String hash) {
        return jdbc.query(SELECT + " WHERE token_hash = ?", mapper, hash).stream().findFirst();
    }

    @Override
    public List<InboundToken> byCompany(String companyId) {
        return jdbc.query(SELECT + " WHERE company_id = ? ORDER BY created_at", mapper, companyId);
    }

    @Override
    public void update(InboundToken t) {
        jdbc.update("UPDATE notification_inbound_token SET name = ?, disabled = ?, last_used_at = ? WHERE id = ?",
                t.name(), t.disabled(), PgTime.ts(t.lastUsedAt()), t.id());
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM notification_inbound_token WHERE id = ?", id);
    }
}
