package com.superagent.storage.jdbc;

import com.superagent.core.gateway.GatewayLimitStore;
import com.superagent.core.gateway.GatewayLimits;
import com.superagent.core.tenant.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;

/**
 * Gateway rate and concurrency counters in {@code gateway_window} / {@code gateway_call}. One company's admissions
 * are serialized with a transaction advisory lock, so two routers racing for the last slot admit only one; a refused
 * request is not counted.
 */
public class PgGatewayLimitStore implements GatewayLimitStore {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public PgGatewayLimitStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    @Override
    public Admission acquire(String companyId, String userId, String callId, GatewayLimits l, Instant now,
                             Duration maxCallAge) {
        return TenantContext.call(companyId, () -> tx.execute(status -> {
            jdbc.query("SELECT pg_advisory_xact_lock(hashtext('superagent-gateway'), hashtext(?))", rs -> { },
                    companyId);
            jdbc.update("DELETE FROM gateway_call WHERE company_id = ? AND started_at < ?", companyId,
                    PgTime.ts(now.minus(maxCallAge)));
            long minute = now.getEpochSecond() / 60;
            if (callId != null) {
                if (l.userConcurrency() > 0 && count("SELECT count(*) FROM gateway_call WHERE company_id = ? "
                        + "AND user_id = ?", companyId, userId) >= l.userConcurrency()) {
                    return new Admission(false, 1, "该用户同时进行的模型调用已达上限（" + l.userConcurrency() + "）");
                }
                if (l.companyConcurrency() > 0 && count("SELECT count(*) FROM gateway_call WHERE company_id = ?",
                        companyId) >= l.companyConcurrency()) {
                    return new Admission(false, 1, "公司同时进行的模型调用已达上限（" + l.companyConcurrency() + "）");
                }
            }
            if (l.userRequestsPerMinute() > 0 && window("u:" + userId, companyId, minute) >= l.userRequestsPerMinute()) {
                return new Admission(false, secondsLeft(now),
                        "该用户每分钟模型调用次数已达上限（" + l.userRequestsPerMinute() + "）");
            }
            if (l.companyRequestsPerMinute() > 0 && window("c", companyId, minute) >= l.companyRequestsPerMinute()) {
                return new Admission(false, secondsLeft(now),
                        "公司每分钟模型调用次数已达上限（" + l.companyRequestsPerMinute() + "）");
            }
            bump("u:" + userId, companyId, minute);
            bump("c", companyId, minute);
            if (callId != null) {
                jdbc.update("INSERT INTO gateway_call (company_id, call_id, user_id, started_at) VALUES (?, ?, ?, ?) "
                        + "ON CONFLICT (company_id, call_id) DO UPDATE SET user_id = EXCLUDED.user_id, "
                        + "started_at = EXCLUDED.started_at", companyId, callId, userId, PgTime.ts(now));
            }
            jdbc.update("DELETE FROM gateway_window WHERE company_id = ? AND window_minute < ?", companyId,
                    minute - 1);
            return Admission.ok();
        }));
    }

    @Override
    public void release(String companyId, String callId) {
        TenantContext.run(companyId, () -> jdbc.update("DELETE FROM gateway_call WHERE company_id = ? AND call_id = ?",
                companyId, callId));
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private int window(String scopeKey, String companyId, long minute) {
        return jdbc.query("SELECT count FROM gateway_window WHERE company_id = ? AND scope_key = ? "
                        + "AND window_minute = ?", (rs, n) -> rs.getInt(1), companyId, scopeKey, minute)
                .stream().findFirst().orElse(0);
    }

    private void bump(String scopeKey, String companyId, long minute) {
        jdbc.update("INSERT INTO gateway_window (company_id, scope_key, window_minute, count) VALUES (?, ?, ?, 1) "
                        + "ON CONFLICT (company_id, scope_key, window_minute) DO UPDATE "
                        + "SET count = gateway_window.count + 1", companyId, scopeKey, minute);
    }

    private static int secondsLeft(Instant now) {
        return (int) (60 - (now.getEpochSecond() % 60));
    }
}
