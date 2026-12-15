package com.superagent.storage.jdbc;

import com.superagent.core.channel.ChannelOutboxMessage;
import com.superagent.core.channel.ChannelOutboxStore;
import com.superagent.core.channel.ChannelSendOrigin;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** MySQL: the outgoing queue, claimed row by row so two workers never take the same message. */
public class MysqlChannelOutboxStore implements ChannelOutboxStore {

    private final JdbcTemplate jdbc;

    public MysqlChannelOutboxStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS channel_outbox (
                  company_id      VARCHAR(64)  NOT NULL,
                  id              VARCHAR(64)  NOT NULL,
                  owner           VARCHAR(128) NOT NULL,
                  channel         VARCHAR(32)  NOT NULL,
                  body            TEXT         NOT NULL,
                  origin          VARCHAR(16)  NOT NULL,
                  approved        TINYINT      NOT NULL,
                  idempotency_key VARCHAR(128),
                  status          VARCHAR(16)  NOT NULL,
                  attempts        INT          NOT NULL,
                  next_at         DATETIME(3)  NOT NULL,
                  external_id     VARCHAR(255),
                  error           VARCHAR(1000),
                  created_at      DATETIME(3)  NOT NULL,
                  updated_at      DATETIME(3)  NOT NULL,
                  format          VARCHAR(16)  NOT NULL DEFAULT 'text',
                  sender_identity VARCHAR(16)  NOT NULL DEFAULT 'bot',
                  attachments     TEXT,
                  PRIMARY KEY (company_id, id),
                  UNIQUE KEY uk_outbox_idem (company_id, idempotency_key),
                  KEY idx_outbox_due (company_id, status, next_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        Integer format = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = SCHEMA() "
                + "AND LOWER(table_name) = 'channel_outbox' AND LOWER(column_name) = 'format'", Integer.class);
        if (format == null || format == 0) {
            jdbc.execute("ALTER TABLE channel_outbox ADD COLUMN format VARCHAR(16) NOT NULL DEFAULT 'text'");
        }
        Integer identity = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = SCHEMA() "
                + "AND LOWER(table_name) = 'channel_outbox' AND LOWER(column_name) = 'sender_identity'", Integer.class);
        if (identity == null || identity == 0) {
            jdbc.execute("ALTER TABLE channel_outbox ADD COLUMN sender_identity VARCHAR(16) NOT NULL DEFAULT 'bot'");
        }
        Integer attachments = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = SCHEMA() "
                + "AND LOWER(table_name) = 'channel_outbox' AND LOWER(column_name) = 'attachments'", Integer.class);
        if (attachments == null || attachments == 0) {
            jdbc.execute("ALTER TABLE channel_outbox ADD COLUMN attachments TEXT");
        }
        Integer destination = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = SCHEMA() "
                + "AND LOWER(table_name) = 'channel_outbox' AND LOWER(column_name) = 'destination'", Integer.class);
        if (destination == null || destination == 0) {
            jdbc.execute("ALTER TABLE channel_outbox ADD COLUMN destination VARCHAR(128)");
        }
    }

    private final RowMapper<ChannelOutboxMessage> mapper = (rs, i) -> new ChannelOutboxMessage(
            rs.getString("id"), rs.getString("owner"), rs.getString("channel"), rs.getString("body"),
            ChannelSendOrigin.valueOf(rs.getString("origin")), rs.getBoolean("approved"),
            rs.getString("idempotency_key"), rs.getString("status"), rs.getInt("attempts"),
            instant(rs, "next_at"), rs.getString("external_id"), rs.getString("error"),
            instant(rs, "created_at"), instant(rs, "updated_at"), rs.getString("format"),
            rs.getString("sender_identity"), rs.getString("attachments"), rs.getString("destination"));

    @Override
    public boolean enqueue(ChannelOutboxMessage m) {
        return jdbc.update("INSERT IGNORE INTO channel_outbox (company_id, id, owner, channel, body, origin, approved, "
                        + "idempotency_key, status, attempts, next_at, external_id, error, created_at, updated_at, format, "
                        + "sender_identity, attachments, destination) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), m.id(), m.owner(), m.channel(), m.body(), m.origin().name(), m.approved(),
                m.idempotencyKey(), m.status(), m.attempts(), utc(m.nextAt()), m.externalId(), m.error(),
                utc(m.createdAt()), utc(m.updatedAt()), m.format(), m.senderIdentity(), m.attachments(),
                m.destination()) > 0;
    }

    @Override
    public List<ChannelOutboxMessage> claimDue(Instant now, int limit) {
        List<String> ids = jdbc.queryForList("SELECT id FROM channel_outbox WHERE company_id = ? AND status = 'pending' "
                        + "AND next_at <= ? ORDER BY next_at LIMIT ?",
                String.class, TenantSchema.company(), utc(now), limit);
        List<ChannelOutboxMessage> claimed = new ArrayList<>();
        for (String id : ids) {
            int changed = jdbc.update("UPDATE channel_outbox SET status = 'sending', updated_at = ? "
                            + "WHERE company_id = ? AND id = ? AND status = 'pending'",
                    utc(Instant.now()), TenantSchema.company(), id);
            if (changed == 1) {
                jdbc.query("SELECT * FROM channel_outbox WHERE company_id = ? AND id = ?", mapper,
                        TenantSchema.company(), id).stream().findFirst().ifPresent(claimed::add);
            }
        }
        return claimed;
    }

    @Override
    public void save(ChannelOutboxMessage m) {
        jdbc.update("UPDATE channel_outbox SET status = ?, attempts = ?, next_at = ?, external_id = ?, error = ?, "
                        + "updated_at = ? WHERE company_id = ? AND id = ?",
                m.status(), m.attempts(), utc(m.nextAt()), m.externalId(), m.error(), utc(m.updatedAt()),
                TenantSchema.company(), m.id());
    }

    @Override
    public List<ChannelOutboxMessage> recent(String owner, int limit) {
        return jdbc.query("SELECT * FROM channel_outbox WHERE company_id = ? AND owner = ? "
                + "ORDER BY created_at DESC LIMIT ?", mapper, TenantSchema.company(), owner, limit);
    }

    @Override
    public List<ChannelOutboxMessage> proposed(int limit) {
        return jdbc.query("SELECT * FROM channel_outbox WHERE company_id = ? AND status = 'proposed' "
                + "ORDER BY created_at LIMIT ?", mapper, TenantSchema.company(), limit);
    }

    @Override
    public java.util.Optional<ChannelOutboxMessage> find(String id) {
        return jdbc.query("SELECT * FROM channel_outbox WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public java.util.Optional<ChannelOutboxMessage> findByExternal(String channel, String externalId) {
        if (externalId == null || externalId.isBlank()) {
            return java.util.Optional.empty();
        }
        return jdbc.query("SELECT * FROM channel_outbox WHERE company_id = ? AND channel = ? AND external_id = ? "
                        + "ORDER BY updated_at DESC LIMIT 1", mapper,
                TenantSchema.company(), channel, externalId).stream().findFirst();
    }

    @Override
    public int deleteBefore(Instant cutoff) {
        return jdbc.update("DELETE FROM channel_outbox WHERE company_id = ? AND updated_at < ? "
                        + "AND status IN ('sent', 'rejected', 'failed')",
                TenantSchema.company(), utc(cutoff));
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        LocalDateTime at = rs.getObject(column, LocalDateTime.class);
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
