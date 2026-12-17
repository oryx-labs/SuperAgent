package com.superagent.storage.jdbc;

import com.superagent.core.verification.VerificationCode;
import com.superagent.core.verification.VerificationStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Optional;

/**
 * Verification codes: a platform table (no {@code company_id}): a code is issued before the person is known to any
 * company.
 */
public class PgVerificationStore implements VerificationStore {

    private final JdbcTemplate jdbc;

    public PgVerificationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(VerificationCode c) {
        jdbc.update("INSERT INTO verification_code (id, phone, ip, code_hash, expires_at, used, failures, locked_until, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                c.id(), c.phone(), c.ip(), c.codeHash(), PgTime.ts(c.expiresAt()), c.used(), c.failures(), PgTime.ts(c.lockedUntil()), PgTime.ts(c.createdAt()));
    }

    @Override
    public Optional<VerificationCode> latest(String phone) {
        return jdbc.query("SELECT * FROM verification_code WHERE phone = ? ORDER BY created_at DESC LIMIT 1", (rs, n) ->
                new VerificationCode(rs.getString("id"), rs.getString("phone"), rs.getString("ip"), rs.getString("code_hash"),
                        PgTime.instant(rs, "expires_at"), rs.getBoolean("used"), rs.getInt("failures"),
                        PgTime.instant(rs, "locked_until"), PgTime.instant(rs, "created_at")), phone)
                .stream().findFirst();
    }

    @Override
    public int countByPhoneSince(String phone, Instant since) {
        return count("phone", phone, since);
    }

    @Override
    public int countByIpSince(String ip, Instant since) {
        return count("ip", ip, since);
    }

    private int count(String column, String value, Instant since) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM verification_code WHERE " + column + " = ? AND created_at >= ?",
                Integer.class, value, PgTime.ts(since));
        return n == null ? 0 : n;
    }

    @Override
    public Optional<Instant> lockedUntil(String phone, Instant now) {
        return jdbc.query("SELECT MAX(locked_until) AS l FROM verification_code WHERE phone = ? AND locked_until > ?",
                (rs, n) -> PgTime.instant(rs, "l"), phone, PgTime.ts(now)).stream().filter(java.util.Objects::nonNull).findFirst();
    }

    @Override
    public int recordFailure(String id, int lockAt, Instant lockUntil) {
        jdbc.update("UPDATE verification_code SET failures = failures + 1 WHERE id = ?", id);
        Integer n = jdbc.queryForObject("SELECT failures FROM verification_code WHERE id = ?", Integer.class, id);
        if (n != null && n >= lockAt) {
            jdbc.update("UPDATE verification_code SET locked_until = ? WHERE id = ?", PgTime.ts(lockUntil), id);
        }
        return n == null ? 0 : n;
    }

    @Override
    public void markUsed(String id) {
        jdbc.update("UPDATE verification_code SET used = TRUE WHERE id = ?", id);
    }

    @Override
    public int deleteCreatedBefore(Instant cutoff) {
        return jdbc.update("DELETE FROM verification_code WHERE created_at < ?", PgTime.ts(cutoff));
    }
}
