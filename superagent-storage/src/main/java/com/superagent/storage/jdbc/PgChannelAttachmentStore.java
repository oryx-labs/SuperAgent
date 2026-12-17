package com.superagent.storage.jdbc;

import com.superagent.core.channel.ChannelAttachment;
import com.superagent.core.channel.ChannelAttachmentStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.Optional;

/** What each channel message carried and which Files entry holds it. */
public class PgChannelAttachmentStore implements ChannelAttachmentStore {

    private final JdbcTemplate jdbc;

    public PgChannelAttachmentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ChannelAttachment> mapper = (rs, i) -> new ChannelAttachment(
            rs.getString("id"), rs.getString("owner"), rs.getString("channel"), rs.getString("message_id"),
            rs.getString("external_key"), rs.getString("name"), rs.getString("mime_type"), rs.getLong("size_bytes"),
            rs.getString("file_id"), rs.getString("sha256"), rs.getString("status"), rs.getString("error"),
            PgTime.instant(rs, "created_at"), rs.getString("transcript"));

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
        jdbc.update("INSERT INTO channel_attachment (company_id, id, owner, channel, message_id, external_key, name, "
                        + "mime_type, size_bytes, file_id, sha256, status, error, created_at, transcript) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, id) DO UPDATE SET"
                        + " owner = EXCLUDED.owner, channel = EXCLUDED.channel, message_id = EXCLUDED.message_id,"
                        + " external_key = EXCLUDED.external_key, name = EXCLUDED.name, mime_type = EXCLUDED.mime_type,"
                        + " size_bytes = EXCLUDED.size_bytes, file_id = EXCLUDED.file_id, sha256 = EXCLUDED.sha256,"
                        + " status = EXCLUDED.status, error = EXCLUDED.error, created_at = EXCLUDED.created_at,"
                        + " transcript = EXCLUDED.transcript",
                TenantSchema.company(), a.id(), a.owner(), a.channel(), a.messageId(), a.externalKey(), a.name(),
                a.mimeType(), a.size(), a.fileId(), a.sha256(), a.status(), a.error(), PgTime.ts(a.createdAt()),
                a.transcript());
    }
}
