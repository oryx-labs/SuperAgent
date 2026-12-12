package com.superagent.storage.jdbc;

import com.superagent.core.channel.ChannelAttachment;
import com.superagent.core.channel.ChannelAttachmentStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/** MySQL: what each channel message carried and which Files entry holds it. */
public class MysqlChannelAttachmentStore implements ChannelAttachmentStore {

    private final JdbcTemplate jdbc;

    public MysqlChannelAttachmentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS channel_attachment (
                  company_id   VARCHAR(64)  NOT NULL,
                  id           VARCHAR(64)  NOT NULL,
                  owner        VARCHAR(128) NOT NULL,
                  channel      VARCHAR(32)  NOT NULL,
                  message_id   VARCHAR(255) NOT NULL,
                  external_key VARCHAR(255) NOT NULL,
                  name         VARCHAR(255),
                  mime_type    VARCHAR(128),
                  size_bytes   BIGINT       NOT NULL,
                  file_id      VARCHAR(64),
                  sha256       VARCHAR(64),
                  status       VARCHAR(16)  NOT NULL,
                  error        VARCHAR(1000),
                  created_at   DATETIME(3)  NOT NULL,
                  transcript   MEDIUMTEXT,
                  PRIMARY KEY (company_id, id),
                  UNIQUE KEY uk_attachment_message (company_id, channel, message_id, external_key),
                  KEY idx_attachment_hash (company_id, sha256)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        Integer transcript = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = SCHEMA() "
                + "AND LOWER(table_name) = 'channel_attachment' AND LOWER(column_name) = 'transcript'", Integer.class);
        if (transcript == null || transcript == 0) {
            jdbc.execute("ALTER TABLE channel_attachment ADD COLUMN transcript MEDIUMTEXT");
        }
    }

    private final RowMapper<ChannelAttachment> mapper = (rs, i) -> new ChannelAttachment(
            rs.getString("id"), rs.getString("owner"), rs.getString("channel"), rs.getString("message_id"),
            rs.getString("external_key"), rs.getString("name"), rs.getString("mime_type"), rs.getLong("size_bytes"),
            rs.getString("file_id"), rs.getString("sha256"), rs.getString("status"), rs.getString("error"),
            instant(rs, "created_at"), rs.getString("transcript"));

    @Override
    public Optional<ChannelAttachment> find(String channel, String messageId, String externalKey) {
        return jdbc.query("SELECT * FROM channel_attachment WHERE company_id = ? AND channel = ? AND message_id = ? "
                        + "AND external_key = ?", mapper, TenantSchema.company(), channel, messageId, externalKey)
                .stream().findFirst();
    }

    @Override
    public Optional<ChannelAttachment> findByHash(String sha256) {
        return jdbc.query("SELECT * FROM channel_attachment WHERE company_id = ? AND sha256 = ? AND file_id IS NOT NULL "
                + "ORDER BY created_at LIMIT 1", mapper, TenantSchema.company(), sha256).stream().findFirst();
    }

    @Override
    public void save(ChannelAttachment a) {
        jdbc.update("REPLACE INTO channel_attachment (company_id, id, owner, channel, message_id, external_key, name, "
                        + "mime_type, size_bytes, file_id, sha256, status, error, created_at, transcript) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), a.id(), a.owner(), a.channel(), a.messageId(), a.externalKey(), a.name(),
                a.mimeType(), a.size(), a.fileId(), a.sha256(), a.status(), a.error(), utc(a.createdAt()),
                a.transcript());
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        LocalDateTime at = rs.getObject(column, LocalDateTime.class);
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
