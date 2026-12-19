package com.superagent.storage.jdbc;

import com.superagent.core.auth.AuthAttemptStore;
import com.superagent.core.tenant.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Failed sign-in attempts in {@code auth_attempt}: one row per company, kind and subject, read and changed under a
 * row lock so two routers failing at once both count. The caller names the company (sign-in happens before any
 * company context is set).
 */
public class PgAuthAttemptStore implements AuthAttemptStore {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public PgAuthAttemptStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    private final RowMapper<Attempt> mapper = (rs, n) -> new Attempt(parse(rs.getString("failures")),
            PgTime.instant(rs, "locked_until"));

    @Override
    public Optional<Attempt> find(String companyId, String kind, String subject) {
        return TenantContext.call(companyId, () -> jdbc.query("SELECT failures, locked_until FROM auth_attempt "
                        + "WHERE company_id = ? AND kind = ? AND subject = ?", mapper, companyId, kind, subject)
                .stream().findFirst());
    }

    @Override
    public Attempt update(String companyId, String kind, String subject, UnaryOperator<Attempt> change) {
        return TenantContext.call(companyId, () -> tx.execute(status -> {
            // Make sure the row exists so it can be locked, then read–compute–write under that lock.
            jdbc.update("INSERT INTO auth_attempt (company_id, kind, subject, failures, locked_until, updated_at) "
                            + "VALUES (?, ?, ?, '', NULL, now()) ON CONFLICT (company_id, kind, subject) DO NOTHING",
                    companyId, kind, subject);
            Attempt current = jdbc.query("SELECT failures, locked_until FROM auth_attempt WHERE company_id = ? "
                            + "AND kind = ? AND subject = ? FOR UPDATE", mapper, companyId, kind, subject).get(0);
            Attempt next = change.apply(current);
            if (next == null) {
                jdbc.update("DELETE FROM auth_attempt WHERE company_id = ? AND kind = ? AND subject = ?",
                        companyId, kind, subject);
                return Attempt.NONE;
            }
            jdbc.update("UPDATE auth_attempt SET failures = ?, locked_until = ?, updated_at = now() "
                            + "WHERE company_id = ? AND kind = ? AND subject = ?",
                    join(next.failures()), PgTime.ts(next.lockedUntil()), companyId, kind, subject);
            return next;
        }));
    }

    @Override
    public void clear(String companyId, String kind, String subject) {
        TenantContext.run(companyId, () -> jdbc.update(
                "DELETE FROM auth_attempt WHERE company_id = ? AND kind = ? AND subject = ?", companyId, kind, subject));
    }

    private static String join(List<Instant> failures) {
        StringBuilder out = new StringBuilder();
        for (Instant at : failures) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append(at.toEpochMilli());
        }
        return out.toString();
    }

    private static List<Instant> parse(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return Arrays.stream(text.split(",")).map(String::strip).filter(s -> !s.isEmpty())
                .map(s -> Instant.ofEpochMilli(Long.parseLong(s))).toList();
    }
}
