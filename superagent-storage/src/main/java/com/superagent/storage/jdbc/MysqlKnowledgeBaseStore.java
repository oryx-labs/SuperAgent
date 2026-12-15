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

/** MySQL knowledge bases, per-person authorisations, and the Agent / project narrowing of the search scope. */
public class MysqlKnowledgeBaseStore implements KnowledgeBaseStore {

    private final JdbcTemplate jdbc;

    public MysqlKnowledgeBaseStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS knowledge_base (
                  company_id  VARCHAR(64)  NOT NULL,
                  id          VARCHAR(64)  NOT NULL,
                  name        VARCHAR(128) NOT NULL,
                  kind        VARCHAR(16)  NOT NULL,
                  endpoint    VARCHAR(1024),
                  config      TEXT,
                  enabled     TINYINT(1)   NOT NULL DEFAULT 1,
                  auth_mode   VARCHAR(16)  NOT NULL DEFAULT 'NONE',
                  health      VARCHAR(16)  NOT NULL DEFAULT 'unknown',
                  last_error  VARCHAR(1024),
                  last_ok_at  DATETIME(3),
                  created_at  DATETIME(3)  NOT NULL,
                  updated_at  DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS knowledge_base_auth (
                  company_id     VARCHAR(64)  NOT NULL,
                  base_id        VARCHAR(64)  NOT NULL,
                  owner          VARCHAR(255) NOT NULL,
                  status         VARCHAR(16)  NOT NULL,
                  credential_ref TEXT,
                  refresh_ref    TEXT,
                  authorized_at  DATETIME(3),
                  expires_at     DATETIME(3),
                  PRIMARY KEY (company_id, base_id, owner)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        if (!TenantSchema.hasColumn(jdbc, "knowledge_base_auth", "refresh_ref")) {
            // An OAuth token (often a JWT) encrypted outgrows the first VARCHAR(255) as well.
            jdbc.execute("ALTER TABLE knowledge_base_auth MODIFY credential_ref TEXT");
            jdbc.execute("ALTER TABLE knowledge_base_auth ADD COLUMN refresh_ref TEXT");
        }
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS knowledge_selection (
                  company_id VARCHAR(64)  NOT NULL,
                  scope_type VARCHAR(16)  NOT NULL,
                  scope_id   VARCHAR(64)  NOT NULL,
                  base_ids   VARCHAR(1024) NOT NULL,
                  updated_at DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, scope_type, scope_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
    }

    private final RowMapper<KnowledgeBase> mapper = (rs, n) -> new KnowledgeBase(
            rs.getString("id"), rs.getString("name"), KnowledgeBaseKind.valueOf(rs.getString("kind")),
            rs.getString("endpoint"), rs.getString("config"), rs.getBoolean("enabled"),
            KnowledgeAuthMode.valueOf(rs.getString("auth_mode")), rs.getString("health"),
            rs.getString("last_error"), instant(rs, "last_ok_at"), instant(rs, "created_at"),
            instant(rs, "updated_at"));

    private final RowMapper<KnowledgeBaseAuth> authMapper = (rs, n) -> new KnowledgeBaseAuth(
            rs.getString("base_id"), rs.getString("owner"), rs.getString("status"),
            rs.getString("credential_ref"), instant(rs, "authorized_at"), instant(rs, "expires_at"),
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
        jdbc.update("REPLACE INTO knowledge_base (company_id, id, name, kind, endpoint, config, enabled, auth_mode, "
                        + "health, last_error, last_ok_at, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), b.id(), b.name(), b.kind().name(), b.endpoint(), b.config(), b.enabled(),
                b.authMode().name(), b.health(), b.lastError(), utc(b.lastOkAt()), utc(b.createdAt()),
                utc(b.updatedAt()));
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
        jdbc.update("REPLACE INTO knowledge_base_auth (company_id, base_id, owner, status, credential_ref, "
                        + "refresh_ref, authorized_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), a.baseId(), a.owner(), a.status(), a.credentialRef(), a.refreshRef(),
                utc(a.authorizedAt()), utc(a.expiresAt()));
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
        jdbc.update("REPLACE INTO knowledge_selection (company_id, scope_type, scope_id, base_ids, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?)", TenantSchema.company(), scopeType, scopeId,
                String.join(",", baseIds), utc(Instant.now()));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime v = rs.getObject(column, LocalDateTime.class);
        return v == null ? null : v.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
