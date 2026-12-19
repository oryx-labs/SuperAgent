package com.superagent.storage.jdbc;

import com.superagent.core.provider.ModelProvider;
import com.superagent.core.provider.ModelProviderStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** The model CLIs this company has installed, their versions and the models each offers. */
public class PgModelProviderStore implements ModelProviderStore {

    private static final String COLUMNS =
            "(company_id, id, provider_key, enabled, installed, can_infer, current_version, latest_version, status, "
                    + "last_checked_at, models_json, models_error, models_source, models_checked_at, created_at, "
                    + "updated_at)";

    private final JdbcTemplate jdbc;

    public PgModelProviderStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ModelProvider> mapper = (rs, n) -> new ModelProvider(
            rs.getString("id"),
            rs.getString("provider_key"),
            rs.getBoolean("enabled"),
            rs.getBoolean("installed"),
            rs.getBoolean("can_infer"),
            emptyToNull(rs.getString("current_version")),
            emptyToNull(rs.getString("latest_version")),
            rs.getString("status"),
            PgTime.instant(rs, "last_checked_at"),
            emptyToNull(rs.getString("models_json")),
            emptyToNull(rs.getString("models_error")),
            emptyToNull(rs.getString("models_source")),
            PgTime.instant(rs, "models_checked_at"),
            PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"));

    @Override
    public List<ModelProvider> list() {
        return jdbc.query("SELECT * FROM model_provider WHERE company_id = ? ORDER BY created_at", mapper,
                TenantSchema.company());
    }

    @Override
    public Optional<ModelProvider> findById(String id) {
        return jdbc.query("SELECT * FROM model_provider WHERE company_id = ? AND id = ?", mapper,
                        TenantSchema.company(), id)
                .stream().findFirst();
    }

    @Override
    public Optional<ModelProvider> findByKey(String providerKey) {
        return jdbc.query("SELECT * FROM model_provider WHERE company_id = ? AND provider_key = ?",
                mapper, TenantSchema.company(), providerKey).stream().findFirst();
    }

    @Override
    public ModelProvider save(ModelProvider p) {
        jdbc.update("INSERT INTO model_provider " + COLUMNS
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, id) DO UPDATE SET provider_key = EXCLUDED.provider_key,"
                        + " enabled = EXCLUDED.enabled, installed = EXCLUDED.installed, can_infer = EXCLUDED.can_infer,"
                        + " current_version = EXCLUDED.current_version, latest_version = EXCLUDED.latest_version,"
                        + " status = EXCLUDED.status, last_checked_at = EXCLUDED.last_checked_at,"
                        + " models_json = EXCLUDED.models_json, models_error = EXCLUDED.models_error,"
                        + " models_source = EXCLUDED.models_source,"
                        + " models_checked_at = EXCLUDED.models_checked_at, updated_at = EXCLUDED.updated_at",
                params(p));
        return p;
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM model_provider WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    private Object[] params(ModelProvider p) {
        return new Object[]{
                TenantSchema.company(), p.id(), p.providerKey(), p.enabled(), p.installed(), p.canInfer(),
                nn(p.currentVersion()), nn(p.latestVersion()), p.status(), PgTime.ts(p.lastCheckedAt()),
                nn(p.modelsJson()), nn(p.modelsError()), nn(p.modelsSource()), PgTime.ts(p.modelsCheckedAt()),
                PgTime.ts(p.createdAt()), PgTime.ts(p.updatedAt())};
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
