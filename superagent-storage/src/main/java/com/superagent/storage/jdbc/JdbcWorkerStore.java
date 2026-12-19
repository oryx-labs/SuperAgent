package com.superagent.storage.jdbc;

import com.superagent.core.worker.RegistrationToken;
import com.superagent.core.worker.Worker;
import com.superagent.core.worker.WorkerStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The platform's Workers. Not company-scoped (see {@link WorkerStore}): a shared Worker belongs to no company;
 * {@code company_id} and {@code owner_id} are for personal Workers, later.
 */
public class JdbcWorkerStore implements WorkerStore {

    private static final String SELECT = "SELECT id, kind, name, isolation, capacity, state, version, info, last_seen_at, "
            + "created_at, company_id, owner_id, desired_isolation FROM worker";
    private static final String SELECT_TOKEN = "SELECT id, name, token_hash, disabled, created_by, created_at, "
            + "last_used_at, company_id FROM worker_registration_token";

    private final JdbcTemplate jdbc;

    public JdbcWorkerStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void create(Worker w, String credentialHash) {
        jdbc.update("INSERT INTO worker (id, kind, name, credential, isolation, capacity, state, version, info, "
                        + "last_seen_at, created_at, company_id, owner_id, desired_isolation) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                w.id(), w.kind().name(), w.name(), credentialHash, w.isolation(), w.capacity(), w.state().name(), w.version(),
                w.info(), PgTime.ts(w.lastSeenAt()), PgTime.ts(w.createdAt()), w.companyId(), w.ownerId(),
                w.desiredIsolation());
    }

    @Override
    public Optional<Worker> find(String id) {
        return jdbc.query(SELECT + " WHERE id = ?", (rs, i) -> worker(rs), id).stream().findFirst();
    }

    @Override
    public List<Worker> list() {
        return jdbc.query(SELECT + " ORDER BY created_at", (rs, i) -> worker(rs));
    }

    @Override
    public List<Worker> ownedBy(String companyId, String userId) {
        return jdbc.query(SELECT + " WHERE kind = 'PERSONAL' AND company_id = ? AND owner_id = ? ORDER BY created_at",
                (rs, i) -> worker(rs), companyId, userId);
    }

    @Override
    public Optional<Worker> byCredentialHash(String hash) {
        return jdbc.query(SELECT + " WHERE credential = ?", (rs, i) -> worker(rs), hash).stream().findFirst();
    }

    @Override
    public void setState(String id, Worker.State state) {
        jdbc.update("UPDATE worker SET state = ? WHERE id = ?", state.name(), id);
    }

    @Override
    public void setCredential(String id, String credentialHash) {
        jdbc.update("UPDATE worker SET credential = ? WHERE id = ?", credentialHash, id);
    }

    @Override
    public void registered(String id, String name, String isolation, int capacity, String version, String info, Instant at) {
        jdbc.update("UPDATE worker SET name = ?, isolation = ?, capacity = ?, version = ?, info = ?, last_seen_at = ? "
                + "WHERE id = ?", name, isolation, capacity, version, info, PgTime.ts(at), id);
    }

    @Override
    public void setDesiredIsolation(String id, String level) {
        jdbc.update("UPDATE worker SET desired_isolation = ? WHERE id = ?",
                level == null || level.isBlank() ? null : level, id);
    }

    @Override
    public Optional<String> options(String id) {
        return jdbc.query("SELECT options FROM worker WHERE id = ?", (rs, i) -> rs.getString(1), id).stream()
                .filter(o -> o != null && !o.isBlank()).findFirst();
    }

    @Override
    public void setOptions(String id, String options) {
        jdbc.update("UPDATE worker SET options = ? WHERE id = ?", options, id);
    }

    @Override
    public void seen(String id, Instant at) {
        jdbc.update("UPDATE worker SET last_seen_at = ? WHERE id = ?", PgTime.ts(at), id);
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM worker WHERE id = ?", id);
    }

    @Override
    public List<RegistrationToken> registrationTokens() {
        return jdbc.query(SELECT_TOKEN + " WHERE company_id = ? ORDER BY created_at, id",
                (rs, i) -> token(rs), TenantSchema.company());
    }

    @Override
    public Optional<RegistrationToken> registrationToken(String id) {
        return jdbc.query(SELECT_TOKEN + " WHERE id = ? AND company_id = ?", (rs, i) -> token(rs), id, TenantSchema.company())
                .stream().findFirst();
    }

    @Override
    public Optional<RegistrationToken> enabledRegistrationTokenByHash(String hash) {
        return jdbc.query(SELECT_TOKEN + " WHERE token_hash = ? AND NOT disabled AND company_id = ?",
                (rs, i) -> token(rs), hash, TenantSchema.company()).stream().findFirst();
    }

    @Override
    public void createRegistrationToken(RegistrationToken t) {
        jdbc.update("INSERT INTO worker_registration_token (id, company_id, name, token_hash, disabled, created_by, created_at, "
                        + "last_used_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                t.id(), t.companyId(), t.name(), t.tokenHash(), t.disabled(), t.createdBy(),
                PgTime.ts(t.createdAt()), PgTime.ts(t.lastUsedAt()));
    }

    @Override
    public void updateRegistrationToken(String id, String name, boolean disabled) {
        jdbc.update("UPDATE worker_registration_token SET name = ?, disabled = ? WHERE id = ? AND company_id = ?",
                name, disabled, id, TenantSchema.company());
    }

    @Override
    public void deleteRegistrationToken(String id) {
        jdbc.update("DELETE FROM worker_registration_token WHERE id = ? AND company_id = ?", id, TenantSchema.company());
    }

    @Override
    public void registrationTokenUsed(String id, Instant at) {
        jdbc.update("UPDATE worker_registration_token SET last_used_at = ? WHERE id = ?", PgTime.ts(at), id);
    }

    private static RegistrationToken token(ResultSet rs) throws SQLException {
        return new RegistrationToken(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5),
                PgTime.instant(rs, "created_at"), PgTime.instant(rs, "last_used_at"), rs.getString(8));
    }

    private static Worker worker(ResultSet rs) throws SQLException {
        return new Worker(rs.getString(1), Worker.Kind.valueOf(rs.getString(2)), rs.getString(3), rs.getString(4),
                rs.getInt(5), Worker.State.valueOf(rs.getString(6)), rs.getString(7), rs.getString(8),
                PgTime.instant(rs, "last_seen_at"), PgTime.instant(rs, "created_at"), rs.getString(11), rs.getString(12),
                rs.getString(13));
    }
}
