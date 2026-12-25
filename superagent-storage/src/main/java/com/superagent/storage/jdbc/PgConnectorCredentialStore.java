package com.superagent.storage.jdbc;

import com.superagent.core.connector.ConnectorCredential;
import com.superagent.core.connector.ConnectorCredentialStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** Each person's own credential for a connector, one row per (connector, owner). */
public class PgConnectorCredentialStore implements ConnectorCredentialStore {

    private static final String INSERT = "(company_id, connector_id, owner, secret_cipher, account_label, updated_at, refresh_cipher, "
            + "expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbc;

    public PgConnectorCredentialStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ConnectorCredential> mapper = (rs, n) -> new ConnectorCredential(
            rs.getString("connector_id"),
            rs.getString("owner"),
            emptyToNull(rs.getString("secret_cipher")),
            emptyToNull(rs.getString("account_label")),
            PgTime.instant(rs, "updated_at"),
            emptyToNull(rs.getString("refresh_cipher")),
            PgTime.instant(rs, "expires_at"));

    @Override
    public Optional<ConnectorCredential> find(String connectorId, String owner) {
        return jdbc.query("SELECT * FROM connector_credential WHERE company_id = ? AND connector_id = ? AND owner = ?",
                mapper, TenantSchema.company(), connectorId, owner).stream().findFirst();
    }

    @Override
    public List<ConnectorCredential> list(String connectorId) {
        return jdbc.query("SELECT * FROM connector_credential WHERE company_id = ? AND connector_id = ?",
                mapper, TenantSchema.company(), connectorId);
    }

    @Override
    public ConnectorCredential save(ConnectorCredential c) {
        jdbc.update("INSERT INTO connector_credential " + INSERT + " ON CONFLICT (company_id, connector_id, owner)"
                        + " DO UPDATE SET secret_cipher = EXCLUDED.secret_cipher, account_label = EXCLUDED.account_label,"
                        + " updated_at = EXCLUDED.updated_at, refresh_cipher = EXCLUDED.refresh_cipher,"
                        + " expires_at = EXCLUDED.expires_at",
                TenantSchema.company(), c.connectorId(), c.owner(), nn(c.secretCipher()), nn(c.accountLabel()),
                PgTime.ts(c.updatedAt()), nn(c.refreshCipher()),
                c.expiresAt() == null ? null : PgTime.ts(c.expiresAt()));
        return c;
    }

    @Override
    public void delete(String connectorId, String owner) {
        jdbc.update("DELETE FROM connector_credential WHERE company_id = ? AND connector_id = ? AND owner = ?",
                TenantSchema.company(), connectorId, owner);
    }

    @Override
    public void deleteByOwner(String owner) {
        jdbc.update("DELETE FROM connector_credential WHERE company_id = ? AND owner = ?",
                TenantSchema.company(), owner);
    }

    @Override
    public void deleteAll(String connectorId) {
        jdbc.update("DELETE FROM connector_credential WHERE company_id = ? AND connector_id = ?",
                TenantSchema.company(), connectorId);
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
