package com.superagent.storage.jdbc;

import com.superagent.core.provider.ProviderCredential;
import com.superagent.core.provider.ProviderCredentialStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The key pool per provider. A delete is a {@code deleted} row (an upsert), so a key that was removed is kept as
 * history; absent values are stored as "" so the columns stay plain strings.
 */
public class PgProviderCredentialStore implements ProviderCredentialStore {

    private static final String COLUMNS = "(company_id, id, provider_key, label, base_url, key_cipher, bearer, priority, enabled, "
            + "status, last_error, checked_at, deleted, created_at, updated_at, source, key_hash)";

    private final JdbcTemplate jdbc;

    public PgProviderCredentialStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ProviderCredential> mapper = (rs, i) -> new ProviderCredential(
            rs.getString("id"), rs.getString("provider_key"), rs.getString("label"), emptyToNull(rs.getString("base_url")),
            rs.getString("key_cipher"), rs.getBoolean("bearer"), rs.getInt("priority"), rs.getBoolean("enabled"),
            rs.getString("status"), emptyToNull(rs.getString("last_error")), PgTime.instant(rs, "checked_at"),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"),
            rs.getString("source") == null || rs.getString("source").isEmpty() ? ProviderCredential.CONSOLE : rs.getString("source"),
            emptyToNull(rs.getString("key_hash")));

    @Override
    public List<ProviderCredential> list(String providerKey) {
        return jdbc.query("SELECT * FROM provider_credential"
                + " WHERE company_id = ? AND provider_key = ? AND NOT deleted ORDER BY priority, created_at", mapper,
                TenantSchema.company(), providerKey);
    }

    @Override
    public Optional<ProviderCredential> find(String id) {
        return jdbc.query("SELECT * FROM provider_credential WHERE company_id = ? AND id = ? AND NOT deleted",
                mapper, TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Set<String> knownKeyHashes(String providerKey) {
        return new HashSet<>(jdbc.queryForList("SELECT key_hash FROM provider_credential"
                + " WHERE company_id = ? AND provider_key = ? AND key_hash <> ''", String.class,
                TenantSchema.company(), providerKey));
    }

    @Override
    public void save(ProviderCredential c) {
        write(c, false);
    }

    @Override
    public void delete(String id) {
        find(id).ifPresent(c -> write(c, true));
    }

    private void write(ProviderCredential c, boolean deleted) {
        jdbc.update("INSERT INTO provider_credential " + COLUMNS + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, id) DO UPDATE SET provider_key = EXCLUDED.provider_key,"
                        + " label = EXCLUDED.label, base_url = EXCLUDED.base_url, key_cipher = EXCLUDED.key_cipher,"
                        + " bearer = EXCLUDED.bearer, priority = EXCLUDED.priority, enabled = EXCLUDED.enabled,"
                        + " status = EXCLUDED.status, last_error = EXCLUDED.last_error, checked_at = EXCLUDED.checked_at,"
                        + " deleted = EXCLUDED.deleted, created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at,"
                        + " source = EXCLUDED.source, key_hash = EXCLUDED.key_hash",
                TenantSchema.company(), c.id(), c.providerKey(), c.label(), nz(c.baseUrl()), c.keyCipher(), c.bearer(),
                c.priority(), c.enabled(), c.status(), nz(c.lastError()), PgTime.ts(c.checkedAt()), deleted,
                PgTime.ts(c.createdAt()), PgTime.ts(deleted ? Instant.now() : c.updatedAt()), c.source(), nz(c.keyHash()));
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }

    private static String emptyToNull(String v) {
        return v == null || v.isEmpty() ? null : v;
    }
}
