package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeAuthMode;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseAuth;
import com.superagent.core.knowledge.KnowledgeBaseKind;
import com.superagent.core.knowledge.KnowledgeBaseStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Knowledge bases, per-person authorisations, and the Agent / project narrowing of the search scope. */
public class PgKnowledgeBaseStore implements KnowledgeBaseStore {

    private final JdbcTemplate jdbc;

    public PgKnowledgeBaseStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<KnowledgeBase> mapper = (rs, n) -> new KnowledgeBase(
            rs.getString("id"), rs.getString("name"), KnowledgeBaseKind.valueOf(rs.getString("kind")),
            rs.getString("endpoint"), rs.getString("config"), rs.getBoolean("enabled"),
            KnowledgeAuthMode.valueOf(rs.getString("auth_mode")), rs.getString("health"),
            rs.getString("last_error"), PgTime.instant(rs, "last_ok_at"), PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"));

    private final RowMapper<KnowledgeBaseAuth> authMapper = (rs, n) -> new KnowledgeBaseAuth(
            rs.getString("base_id"), rs.getString("owner"), rs.getString("status"),
            rs.getString("credential_ref"), PgTime.instant(rs, "authorized_at"), PgTime.instant(rs, "expires_at"),
            rs.getString("refresh_ref"));

    @Override
    public List<KnowledgeBase> list() {
        return jdbc.query("SELECT * FROM knowledge_base WHERE company_id = ? ORDER BY kind, name",
                mapper, TenantSchema.company());
    }

    @Override
    public Optional<KnowledgeBase> find(String id) {
        return jdbc.query("SELECT * FROM knowledge_base WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public KnowledgeBase save(KnowledgeBase b) {
        jdbc.update("INSERT INTO knowledge_base (company_id, id, name, kind, endpoint, config, enabled, auth_mode, "
                        + "health, last_error, last_ok_at, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, id) DO UPDATE SET"
                        + " name = EXCLUDED.name, kind = EXCLUDED.kind, endpoint = EXCLUDED.endpoint,"
                        + " config = EXCLUDED.config, enabled = EXCLUDED.enabled, auth_mode = EXCLUDED.auth_mode,"
                        + " health = EXCLUDED.health, last_error = EXCLUDED.last_error, last_ok_at = EXCLUDED.last_ok_at,"
                        + " created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), b.id(), b.name(), b.kind().name(), b.endpoint(), b.config(), b.enabled(),
                b.authMode().name(), b.health(), b.lastError(), PgTime.ts(b.lastOkAt()), PgTime.ts(b.createdAt()),
                PgTime.ts(b.updatedAt()));
        return b;
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM knowledge_base WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    @Override
    public Optional<KnowledgeBaseAuth> auth(String baseId, String owner) {
        return jdbc.query("SELECT * FROM knowledge_base_auth WHERE company_id = ? AND base_id = ? AND owner = ?",
                authMapper, TenantSchema.company(), baseId, owner).stream().findFirst();
    }

    @Override
    public List<KnowledgeBaseAuth> auths(String owner) {
        return jdbc.query("SELECT * FROM knowledge_base_auth WHERE company_id = ? AND owner = ?",
                authMapper, TenantSchema.company(), owner);
    }

    @Override
    public void saveAuth(KnowledgeBaseAuth a) {
        jdbc.update("INSERT INTO knowledge_base_auth (company_id, base_id, owner, status, credential_ref, "
                        + "refresh_ref, authorized_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, base_id, owner) DO UPDATE SET status = EXCLUDED.status,"
                        + " credential_ref = EXCLUDED.credential_ref, refresh_ref = EXCLUDED.refresh_ref,"
                        + " authorized_at = EXCLUDED.authorized_at, expires_at = EXCLUDED.expires_at",
                TenantSchema.company(), a.baseId(), a.owner(), a.status(), a.credentialRef(), a.refreshRef(),
                PgTime.ts(a.authorizedAt()), PgTime.ts(a.expiresAt()));
    }

    @Override
    public void deleteAuths(String baseId) {
        jdbc.update("DELETE FROM knowledge_base_auth WHERE company_id = ? AND base_id = ?", TenantSchema.company(),
                baseId);
    }

    @Override
    public List<String> selection(String scopeType, String scopeId) {
        return jdbc.queryForList("SELECT base_ids FROM knowledge_selection WHERE company_id = ? AND scope_type = ? "
                        + "AND scope_id = ?", String.class, TenantSchema.company(), scopeType, scopeId).stream()
                .findFirst()
                .map(raw -> Arrays.stream(raw.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList())
                .orElse(List.of());
    }

    @Override
    public void saveSelection(String scopeType, String scopeId, List<String> baseIds) {
        if (baseIds == null || baseIds.isEmpty()) {
            jdbc.update("DELETE FROM knowledge_selection WHERE company_id = ? AND scope_type = ? AND scope_id = ?",
                    TenantSchema.company(), scopeType, scopeId);
            return;
        }
        jdbc.update("INSERT INTO knowledge_selection (company_id, scope_type, scope_id, base_ids, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?) ON CONFLICT (company_id, scope_type, scope_id) DO UPDATE SET"
                        + " base_ids = EXCLUDED.base_ids, updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), scopeType, scopeId,
                String.join(",", baseIds), PgTime.ts(Instant.now()));
    }

}
