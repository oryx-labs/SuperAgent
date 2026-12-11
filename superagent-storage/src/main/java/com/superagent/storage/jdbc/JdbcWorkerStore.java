package com.superagent.storage.jdbc;

import com.superagent.core.worker.RegistrationToken;
import com.superagent.core.worker.Worker;
import com.superagent.core.worker.WorkerStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The platform's Workers in MySQL. Not company-scoped (see {@link WorkerStore}): a shared Worker belongs to no company;
 * {@code company_id} and {@code owner_id} are for personal Workers, later.
 */
public class JdbcWorkerStore implements WorkerStore {

    public static final String MYSQL_DDL = """
            CREATE TABLE IF NOT EXISTS worker (
              id            VARCHAR(64)  NOT NULL PRIMARY KEY,
              kind          VARCHAR(16)  NOT NULL,
              company_id    VARCHAR(64),
              owner_id      VARCHAR(128),
              name          VARCHAR(128) NOT NULL,
              credential    VARCHAR(255) NOT NULL,
              isolation     VARCHAR(32)  NOT NULL,
              capacity      INT          NOT NULL,
              state         VARCHAR(16)  NOT NULL,
              version       VARCHAR(64),
              info          TEXT,
              options       TEXT,
              last_seen_at  DATETIME(3),
              created_at    DATETIME(3)  NOT NULL,
              UNIQUE KEY uk_worker_credential (credential)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;

    public static final String MYSQL_TOKEN_DDL = """
            CREATE TABLE IF NOT EXISTS worker_registration_token (
              id           VARCHAR(64)  NOT NULL PRIMARY KEY,
              company_id   VARCHAR(64)  NOT NULL,
              name         VARCHAR(128) NOT NULL,
              token_hash   CHAR(64)     NOT NULL,
              disabled     BOOLEAN      NOT NULL DEFAULT FALSE,
              created_by   VARCHAR(128) NOT NULL,
              created_at   DATETIME(3)  NOT NULL,
              last_used_at DATETIME(3),
              UNIQUE KEY uk_worker_registration_token_hash (token_hash)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;

    private static final String SELECT = "SELECT id, kind, name, isolation, capacity, state, version, info, last_seen_at, "
            + "created_at, company_id, owner_id FROM worker";
    private static final String SELECT_TOKEN = "SELECT id, name, token_hash, disabled, created_by, created_at, "
            + "last_used_at, company_id FROM worker_registration_token";

    private final JdbcTemplate jdbc;

    public JdbcWorkerStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        // The company Workers before were scoped by company and had a token per Worker: dropped, not migrated (they
        // register again with the platform's registration token).
        if (TenantSchema.hasColumn(jdbc, "worker", "token_hash")) {
            jdbc.execute("DROP TABLE worker");
        }
        jdbc.execute(MYSQL_DDL);
        // The one registration token before becomes one of many, still working for Workers that haven't registered yet.
        if (TenantSchema.hasColumn(jdbc, "worker_registration_token", "token_hash")
                && !TenantSchema.hasColumn(jdbc, "worker_registration_token", "name")) {
            jdbc.execute("ALTER TABLE worker_registration_token RENAME TO worker_registration_token_before");
            jdbc.execute(MYSQL_TOKEN_DDL);
            jdbc.update("INSERT INTO worker_registration_token (id, company_id, name, token_hash, disabled, created_by, "
                            + "created_at, last_used_at) SELECT CONCAT('legacy-', id), ?, 'Default', token_hash, FALSE, created_by, "
                            + "created_at, NULL FROM worker_registration_token_before",
                    com.superagent.core.tenant.Company.DEFAULT_ID);
            jdbc.execute("DROP TABLE worker_registration_token_before");
        }
        jdbc.execute(MYSQL_TOKEN_DDL);
    }

    @Override
    public void create(Worker w, String credentialHash) {
        jdbc.update("INSERT INTO worker (id, kind, name, credential, isolation, capacity, state, version, info, "
                        + "last_seen_at, created_at, company_id, owner_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                w.id(), w.kind().name(), w.name(), credentialHash, w.isolation(), w.capacity(), w.state().name(), w.version(),
                w.info(), w.lastSeenAt() == null ? null : Timestamp.from(w.lastSeenAt()), Timestamp.from(w.createdAt()),
                w.companyId(), w.ownerId());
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
                + "WHERE id = ?", name, isolation, capacity, version, info, Timestamp.from(at), id);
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
        jdbc.update("UPDATE worker SET last_seen_at = ? WHERE id = ?", Timestamp.from(at), id);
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
        return jdbc.query(SELECT_TOKEN + " WHERE token_hash = ? AND disabled = FALSE AND company_id = ?",
                (rs, i) -> token(rs), hash, TenantSchema.company()).stream().findFirst();
    }

    @Override
    public void createRegistrationToken(RegistrationToken t) {
        jdbc.update("INSERT INTO worker_registration_token (id, company_id, name, token_hash, disabled, created_by, created_at, "
                        + "last_used_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                t.id(), t.companyId(), t.name(), t.tokenHash(), t.disabled(), t.createdBy(),
                Timestamp.from(t.createdAt()), t.lastUsedAt() == null ? null : Timestamp.from(t.lastUsedAt()));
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
        jdbc.update("UPDATE worker_registration_token SET last_used_at = ? WHERE id = ?", Timestamp.from(at), id);
    }

    private static RegistrationToken token(ResultSet rs) throws SQLException {
        Timestamp used = rs.getTimestamp(7);
        return new RegistrationToken(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5),
                rs.getTimestamp(6).toInstant(), used == null ? null : used.toInstant(), rs.getString(8));
    }

    private static Worker worker(ResultSet rs) throws SQLException {
        Timestamp seen = rs.getTimestamp(9);
        return new Worker(rs.getString(1), Worker.Kind.valueOf(rs.getString(2)), rs.getString(3), rs.getString(4),
                rs.getInt(5), Worker.State.valueOf(rs.getString(6)), rs.getString(7), rs.getString(8),
                seen == null ? null : seen.toInstant(), rs.getTimestamp(10).toInstant(), rs.getString(11), rs.getString(12));
    }
}
