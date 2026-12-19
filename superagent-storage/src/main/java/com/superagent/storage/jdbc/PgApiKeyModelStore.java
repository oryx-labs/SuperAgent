package com.superagent.storage.jdbc;

import com.superagent.core.apikey.ApiKeyModel;
import com.superagent.core.apikey.ApiKeyModelStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

/** The models each API key lists, per company, in {@code api_key_model}. */
public class PgApiKeyModelStore implements ApiKeyModelStore {

    private final JdbcTemplate jdbc;

    public PgApiKeyModelStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void replaceKey(String keyId, List<ApiKeyModel> models) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM api_key_model WHERE company_id = ? AND key_id = ?", company, keyId);
        for (ApiKeyModel m : models) {
            jdbc.update("INSERT INTO api_key_model (company_id, key_id, model_id, cli, source) VALUES (?, ?, ?, ?, ?)"
                            + " ON CONFLICT (company_id, key_id, model_id, source) DO NOTHING",
                    company, keyId, m.modelId(), m.cli(), m.source());
        }
    }

    @Override
    public void deleteKey(String keyId) {
        jdbc.update("DELETE FROM api_key_model WHERE company_id = ? AND key_id = ?", TenantSchema.company(), keyId);
    }

    @Override
    public List<ApiKeyModel> list() {
        return jdbc.query("SELECT key_id, model_id, cli, source FROM api_key_model WHERE company_id = ?"
                        + " ORDER BY model_id, key_id, source",
                (rs, n) -> new ApiKeyModel(rs.getString("key_id"), rs.getString("model_id"),
                        rs.getString("cli"), rs.getString("source")),
                TenantSchema.company());
    }
}
