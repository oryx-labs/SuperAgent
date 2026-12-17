package com.superagent.storage.jdbc;

import com.superagent.core.mfa.MfaSetting;
import com.superagent.core.mfa.MfaStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Second factors ({@code user_mfa}): one row per user, the secret encrypted by the caller. */
public class PgMfaStore implements MfaStore {

    private final JdbcTemplate jdbc;

    public PgMfaStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
                s.secretCipher(), s.enabled(), String.join(",", s.recoveryHashes()), PgTime.ts(s.confirmedAt()),
                s.lastCounter(), company, s.userId());
        if (updated == 0) {
            jdbc.update("INSERT INTO user_mfa (company_id, user_id, secret, enabled, recovery_hashes, created_at,"
                            + " confirmed_at, last_counter) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    company, s.userId(), s.secretCipher(), s.enabled(), String.join(",", s.recoveryHashes()),
                    PgTime.ts(s.createdAt()), PgTime.ts(s.confirmedAt()), s.lastCounter());
        }
        return s;
    }

    @Override
    public void delete(String userId) {
        jdbc.update("DELETE FROM user_mfa WHERE company_id = ? AND user_id = ?", TenantSchema.company(), userId);
    }

    private static MfaSetting row(ResultSet rs) throws SQLException {
        return new MfaSetting(rs.getString("user_id"), rs.getString("secret"), rs.getBoolean("enabled"),
                hashes(rs.getString("recovery_hashes")), PgTime.instant(rs, "created_at"),
                PgTime.instant(rs, "confirmed_at"), rs.getObject("last_counter", Long.class));
    }

    private static List<String> hashes(String csv) {
        return csv == null || csv.isBlank() ? List.of()
                : Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
