package com.superagent.storage.jdbc;

import com.superagent.core.cluster.ClusterLease;
import com.superagent.core.cluster.ClusterLeaseStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Cluster-wide leases in PostgreSQL: taking an expired lease bumps the fencing version; two nodes racing both fall
 * through to the insert, and ON CONFLICT DO NOTHING lets exactly one win.
 */
public class PgClusterLeaseStore implements ClusterLeaseStore {

    private static final String SELECT = "SELECT lease_key, owner, version, expires_at, updated_at FROM cluster_lease";

    private final JdbcTemplate jdbc;

    public PgClusterLeaseStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long acquire(String leaseKey, String owner, Instant now, Instant expiresAt) {
        // A takeover (owner changes) bumps the fencing version; the holder renewing keeps it.
        int updated = jdbc.update("UPDATE cluster_lease SET expires_at = ?, updated_at = ?, "
                        + "version = CASE WHEN owner = ? THEN version ELSE version + 1 END, owner = ? "
                        + "WHERE lease_key = ? AND (expires_at <= ? OR owner = ?)",
                PgTime.ts(expiresAt), PgTime.ts(now), owner, owner, leaseKey, PgTime.ts(now), owner);
        if (updated == 1) {
            Long version = jdbc.queryForObject("SELECT version FROM cluster_lease WHERE lease_key = ? AND owner = ?",
                    Long.class, leaseKey, owner);
            return version == null ? 0 : version;
        }
        int inserted = jdbc.update("INSERT INTO cluster_lease (lease_key, owner, version, expires_at, updated_at) "
                        + "VALUES (?, ?, 1, ?, ?) ON CONFLICT (lease_key) DO NOTHING",
                leaseKey, owner, PgTime.ts(expiresAt), PgTime.ts(now));
        return inserted == 1 ? 1 : 0;
    }

    @Override
    public boolean renew(String leaseKey, String owner, long version, Instant now, Instant expiresAt) {
        return jdbc.update("UPDATE cluster_lease SET expires_at = ?, updated_at = ? "
                        + "WHERE lease_key = ? AND owner = ? AND version = ? AND expires_at > ?",
                PgTime.ts(expiresAt), PgTime.ts(now), leaseKey, owner, version, PgTime.ts(now)) == 1;
    }

    @Override
    public boolean release(String leaseKey, String owner, long version, Instant now) {
        // The row stays (version keeps counting up); the lease is expired so the next acquirer takes it.
        return jdbc.update("UPDATE cluster_lease SET expires_at = ?, updated_at = ? "
                        + "WHERE lease_key = ? AND owner = ? AND version = ? AND expires_at > ?",
                PgTime.ts(now), PgTime.ts(now), leaseKey, owner, version, PgTime.ts(now)) == 1;
    }

    @Override
    public boolean owns(String leaseKey, String owner, long version, Instant now) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM cluster_lease WHERE lease_key = ? AND owner = ? "
                + "AND version = ? AND expires_at > ?", Integer.class, leaseKey, owner, version, PgTime.ts(now));
        return n != null && n > 0;
    }

    @Override
    public Optional<ClusterLease> find(String leaseKey) {
        return jdbc.query(SELECT + " WHERE lease_key = ?", (rs, i) -> lease(rs), leaseKey).stream().findFirst();
    }

    @Override
    public List<ClusterLease> list() {
        return jdbc.query(SELECT + " ORDER BY lease_key", (rs, i) -> lease(rs));
    }

    private static ClusterLease lease(ResultSet rs) throws SQLException {
        return new ClusterLease(rs.getString("lease_key"), rs.getString("owner"), rs.getLong("version"),
                PgTime.instant(rs, "expires_at"), PgTime.instant(rs, "updated_at"));
    }
}
