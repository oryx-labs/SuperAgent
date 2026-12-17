package com.superagent.storage.jdbc;

import com.superagent.core.requirement.RequirementSourceConfig;
import com.superagent.core.requirement.RequirementSourceConfigStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Optional;

/** One company's requirement source configuration: a single row per company. */
public class PgRequirementSourceConfigStore implements RequirementSourceConfigStore {

    private final JdbcTemplate jdbc;

    public PgRequirementSourceConfigStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<RequirementSourceConfig> find() {
        return jdbc.query("SELECT source_key, connector_id, mapping_json, state, confirmed_by, confirmed_at, updated_at"
                        + " FROM requirement_source_config WHERE company_id = ?",
                (rs, i) -> new RequirementSourceConfig(rs.getString(1), rs.getString(2), rs.getString(3),
                        RequirementSourceConfig.State.valueOf(rs.getString(4)), rs.getString(5),
                        PgTime.instant(rs, "confirmed_at"), PgTime.instant(rs, "updated_at")),
                TenantSchema.company()).stream().findFirst();
    }

    @Override
    public void save(RequirementSourceConfig c) {
        jdbc.update("INSERT INTO requirement_source_config (company_id, source_key, connector_id, mapping_json, state,"
                        + " confirmed_by, confirmed_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id) DO UPDATE SET source_key = EXCLUDED.source_key, connector_id ="
                        + " EXCLUDED.connector_id, mapping_json = EXCLUDED.mapping_json, state = EXCLUDED.state,"
                        + " confirmed_by = EXCLUDED.confirmed_by, confirmed_at = EXCLUDED.confirmed_at, updated_at ="
                        + " EXCLUDED.updated_at",
                TenantSchema.company(), c.sourceKey(), c.connectorId(), c.mappingJson(), c.state().name(),
                c.confirmedBy(), c.confirmedAt() == null ? null : PgTime.ts(c.confirmedAt()),
                PgTime.ts(c.updatedAt() == null ? Instant.now() : c.updatedAt()));
    }
}
