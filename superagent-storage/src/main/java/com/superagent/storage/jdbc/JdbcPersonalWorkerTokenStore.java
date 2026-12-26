package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;
import com.superagent.core.worker.PersonalWorkerToken;
import com.superagent.core.worker.PersonalWorkerTokenStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Long-lived tokens for employees' own computers ({@code personal_worker_token}); found by hash alone. */
public class JdbcPersonalWorkerTokenStore implements PersonalWorkerTokenStore {

    private static final String COLUMNS = "id, company_id, user_id, name, token_hash, created_at, last_used_at";

    private final JdbcTemplate jdbc;

    public JdbcPersonalWorkerTokenStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void add(PersonalWorkerToken t) {
        jdbc.update("INSERT INTO personal_worker_token (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?)",
                t.id(), TenantContext.require(), t.userId(), t.name(), t.tokenHash(), PgTime.ts(t.createdAt()),
                t.lastUsedAt() == null ? null : PgTime.ts(t.lastUsedAt()));
    }

    @Override
    public Optional<PersonalWorkerToken> findByHash(String tokenHash) {
        return jdbc.query("SELECT " + COLUMNS + " FROM personal_worker_token WHERE token_hash = ?",
                (rs, i) -> row(rs), tokenHash).stream().findFirst();
    }

    @Override
    public List<PersonalWorkerToken> list(String userId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM personal_worker_token WHERE company_id = ? AND user_id = ?"
                + " ORDER BY created_at DESC", (rs, i) -> row(rs), TenantContext.require(), userId);
    }

    @Override
    public Optional<PersonalWorkerToken> find(String id, String userId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM personal_worker_token"
                + " WHERE company_id = ? AND user_id = ? AND id = ?", (rs, i) -> row(rs),
                TenantContext.require(), userId, id).stream().findFirst();
    }

    @Override
    public void used(String id, Instant at) {
        jdbc.update("UPDATE personal_worker_token SET last_used_at = ? WHERE id = ?", PgTime.ts(at), id);
    }

    @Override
    public boolean delete(String id, String userId) {
        return jdbc.update("DELETE FROM personal_worker_token WHERE company_id = ? AND user_id = ? AND id = ?",
                TenantContext.require(), userId, id) == 1;
    }

    @Override
    public void deleteAll(String companyId, String userId) {
        jdbc.update("DELETE FROM personal_worker_token WHERE company_id = ? AND user_id = ?", companyId, userId);
    }

    private static PersonalWorkerToken row(ResultSet rs) throws SQLException {
        return new PersonalWorkerToken(rs.getString("id"), rs.getString("company_id"), rs.getString("user_id"),
                rs.getString("name"), rs.getString("token_hash"), PgTime.instant(rs, "created_at"),
                rs.getTimestamp("last_used_at") == null ? null : PgTime.instant(rs, "last_used_at"));
    }
}
