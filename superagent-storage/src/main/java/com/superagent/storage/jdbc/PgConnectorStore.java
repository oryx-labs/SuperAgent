package com.superagent.storage.jdbc;

import com.superagent.core.connector.Connector;
import com.superagent.core.connector.ConnectorAuthMethod;
import com.superagent.core.connector.ConnectorCategory;
import com.superagent.core.connector.ConnectorKind;
import com.superagent.core.connector.ConnectorStore;
import com.superagent.core.connector.ConnectorTransport;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** Connectors the company has connected, upserted whole. */
public class PgConnectorStore implements ConnectorStore {

    private static final String COLUMNS = "(company_id, id, name, description, kind, auth_method, enabled, transport, endpoint, "
            + "token_env, created_at, updated_at, category, is_required)";
    private static final String VALUES = "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbc;

    public PgConnectorStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<Connector> mapper = (rs, n) -> new Connector(
            rs.getString("id"),
            rs.getString("name"),
            emptyToNull(rs.getString("description")),
            ConnectorKind.valueOf(rs.getString("kind")),
            ConnectorAuthMethod.valueOf(rs.getString("auth_method")),
            rs.getBoolean("enabled"),
            ConnectorTransport.valueOf(rs.getString("transport")),
            emptyToNull(rs.getString("endpoint")),
            emptyToNull(rs.getString("token_env")),
            PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"),
            // Rows written before categories existed read as OTHER.
            categoryOf(rs.getString("category")),
            rs.getBoolean("is_required"));

    @Override
    public List<Connector> listConnectors() {
        return jdbc.query("SELECT * FROM connector WHERE company_id = ? ORDER BY created_at", mapper,
                TenantSchema.company());
    }

    @Override
    public Optional<Connector> findConnector(String id) {
        return jdbc.query("SELECT * FROM connector WHERE company_id = ? AND id = ?", mapper,
                        TenantSchema.company(), id)
                .stream().findFirst();
    }

    @Override
    public Connector save(Connector c) {
        jdbc.update("INSERT INTO connector " + COLUMNS + " VALUES " + VALUES + " ON CONFLICT (company_id, id) DO UPDATE SET"
                + " name = EXCLUDED.name, description = EXCLUDED.description, kind = EXCLUDED.kind,"
                + " auth_method = EXCLUDED.auth_method, enabled = EXCLUDED.enabled, transport = EXCLUDED.transport,"
                + " endpoint = EXCLUDED.endpoint, token_env = EXCLUDED.token_env, created_at = EXCLUDED.created_at,"
                + " updated_at = EXCLUDED.updated_at, category = EXCLUDED.category, is_required = EXCLUDED.is_required",
                params(c));
        return c;
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM connector WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    private Object[] params(Connector c) {
        return new Object[]{TenantSchema.company(), c.id(), c.name(), nn(c.description()), c.kind().name(),
                c.authMethod().name(), c.enabled(), c.transport().name(), nn(c.endpoint()), nn(c.tokenEnv()),
                PgTime.ts(c.createdAt()), PgTime.ts(c.updatedAt()), c.category().name(), c.required()};
    }

    private static ConnectorCategory categoryOf(String name) {
        if (name == null || name.isBlank()) {
            return ConnectorCategory.OTHER;
        }
        try {
            return ConnectorCategory.valueOf(name);
        } catch (IllegalArgumentException e) {
            return ConnectorCategory.OTHER;
        }
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
