package com.superagent.storage.jdbc;

import com.superagent.core.mfa.MfaSetting;
import com.superagent.core.mfa.MfaStore;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** MySQL second factors ({@code user_mfa}): one row per user, the secret encrypted by the caller. */
public class MysqlMfaStore implements MfaStore {

    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS user_mfa (
              company_id      VARCHAR(64)  NOT NULL,
              user_id         VARCHAR(64)  NOT NULL,
              secret          VARCHAR(512) NOT NULL,
              enabled         TINYINT(1)   NOT NULL DEFAULT 0,
              recovery_hashes TEXT,
              created_at      DATETIME(3)  NOT NULL,
              confirmed_at    DATETIME(3),
              last_counter    BIGINT,
              PRIMARY KEY (company_id, user_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;

    private final JdbcTemplate jdbc;

    public MysqlMfaStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, DDL);
        if (!TenantSchema.hasColumn(jdbc, "user_mfa", "last_counter")) {
            jdbc.execute("ALTER TABLE user_mfa ADD COLUMN last_counter BIGINT");
        }
    }

    @Override
    public Optional<MfaSetting> find(String userId) {
        return jdbc.query("SELECT * FROM user_mfa WHERE company_id = ? AND user_id = ?",
                (rs, n) -> row(rs), TenantSchema.company(), userId).stream().findFirst();
    }

    @Override
    public MfaSetting save(MfaSetting s) {
        String company = TenantSchema.company();
        int updated = jdbc.update("UPDATE user_mfa SET secret = ?, enabled = ?, recovery_hashes = ?, confirmed_at = ?,"
                        + " last_counter = ? WHERE company_id = ? AND user_id = ?",
                s.secretCipher(), s.enabled(), String.join(",", s.recoveryHashes()), utc(s.confirmedAt()),
                s.lastCounter(), company, s.userId());
        if (updated == 0) {
            jdbc.update("INSERT INTO user_mfa (company_id, user_id, secret, enabled, recovery_hashes, created_at,"
                            + " confirmed_at, last_counter) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    company, s.userId(), s.secretCipher(), s.enabled(), String.join(",", s.recoveryHashes()),
                    utc(s.createdAt()), utc(s.confirmedAt()), s.lastCounter());
        }
        return s;
    }

    @Override
    public void delete(String userId) {
        jdbc.update("DELETE FROM user_mfa WHERE company_id = ? AND user_id = ?", TenantSchema.company(), userId);
    }

    private static MfaSetting row(ResultSet rs) throws SQLException {
        long counter = rs.getLong("last_counter");
        return new MfaSetting(rs.getString("user_id"), rs.getString("secret"), rs.getBoolean("enabled"),
                hashes(rs.getString("recovery_hashes")), instant(rs, "created_at"), instant(rs, "confirmed_at"),
                rs.wasNull() ? null : counter);
    }

    private static List<String> hashes(String csv) {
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
