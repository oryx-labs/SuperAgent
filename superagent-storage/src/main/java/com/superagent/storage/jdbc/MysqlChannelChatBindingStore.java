package com.superagent.storage.jdbc;

import com.superagent.core.channel.ChannelChatBinding;
import com.superagent.core.channel.ChannelChatBindingStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/** MySQL: one row per chat, naming the project it belongs to. */
public class MysqlChannelChatBindingStore implements ChannelChatBindingStore {

    private final JdbcTemplate jdbc;

    public MysqlChannelChatBindingStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS channel_chat (
                  company_id       VARCHAR(64)  NOT NULL,
                  channel          VARCHAR(32)  NOT NULL,
                  external_chat_id VARCHAR(128) NOT NULL,
                  project_id       VARCHAR(64)  NOT NULL,
                  bound_by         VARCHAR(128) NOT NULL,
                  created_at       DATETIME(3)  NOT NULL,
                  updated_at       DATETIME(3)  NOT NULL,
                  robot_webhook    VARCHAR(1024),
                  PRIMARY KEY (company_id, channel, external_chat_id),
                  KEY idx_chat_project (company_id, project_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        Integer webhook = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = SCHEMA() "
                + "AND LOWER(table_name) = 'channel_chat' AND LOWER(column_name) = 'robot_webhook'", Integer.class);
        if (webhook == null || webhook == 0) {
            jdbc.execute("ALTER TABLE channel_chat ADD COLUMN robot_webhook VARCHAR(1024)");
        }
    }

    private final RowMapper<ChannelChatBinding> mapper = (rs, i) -> new ChannelChatBinding(
            rs.getString("channel"), rs.getString("external_chat_id"), rs.getString("project_id"),
            rs.getString("bound_by"), instant(rs, "created_at"), instant(rs, "updated_at"),
            rs.getString("robot_webhook"));

    @Override
    public Optional<ChannelChatBinding> find(String channel, String externalChatId) {
        return jdbc.query("SELECT * FROM channel_chat WHERE company_id = ? AND channel = ? AND external_chat_id = ?",
                mapper, TenantSchema.company(), channel, externalChatId).stream().findFirst();
    }

    @Override
    public void save(ChannelChatBinding b) {
        jdbc.update("REPLACE INTO channel_chat (company_id, channel, external_chat_id, project_id, bound_by, "
                        + "created_at, updated_at, robot_webhook) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), b.channel(), b.externalChatId(), b.projectId(), b.boundBy(),
                utc(b.createdAt()), utc(b.updatedAt()), b.robotWebhook());
    }

    @Override
    public void delete(String channel, String externalChatId) {
        jdbc.update("DELETE FROM channel_chat WHERE company_id = ? AND channel = ? AND external_chat_id = ?",
                TenantSchema.company(), channel, externalChatId);
    }

    @Override
    public List<ChannelChatBinding> byProject(String projectId) {
        return jdbc.query("SELECT * FROM channel_chat WHERE company_id = ? AND project_id = ?",
                mapper, TenantSchema.company(), projectId);
    }

    @Override
    public List<ChannelChatBinding> list() {
        return jdbc.query("SELECT * FROM channel_chat WHERE company_id = ? ORDER BY created_at DESC",
                mapper, TenantSchema.company());
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        LocalDateTime at = rs.getObject(column, LocalDateTime.class);
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
