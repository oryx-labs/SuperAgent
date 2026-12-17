package com.superagent.storage.jdbc;

import com.superagent.core.channel.ChannelChatBinding;
import com.superagent.core.channel.ChannelChatBindingStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** One row per chat, naming the project it belongs to. */
public class PgChannelChatBindingStore implements ChannelChatBindingStore {

    private final JdbcTemplate jdbc;

    public PgChannelChatBindingStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ChannelChatBinding> mapper = (rs, i) -> new ChannelChatBinding(
            rs.getString("channel"), rs.getString("external_chat_id"), rs.getString("project_id"),
            rs.getString("bound_by"), PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"),
            rs.getString("robot_webhook"));

    @Override
    public Optional<ChannelChatBinding> find(String channel, String externalChatId) {
        return jdbc.query("SELECT * FROM channel_chat WHERE company_id = ? AND channel = ? AND external_chat_id = ?",
                mapper, TenantSchema.company(), channel, externalChatId).stream().findFirst();
    }

    @Override
    public void save(ChannelChatBinding b) {
        jdbc.update("INSERT INTO channel_chat (company_id, channel, external_chat_id, project_id, bound_by, "
                        + "created_at, updated_at, robot_webhook) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, channel, external_chat_id) DO UPDATE SET project_id = EXCLUDED.project_id,"
                        + " bound_by = EXCLUDED.bound_by, created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at,"
                        + " robot_webhook = EXCLUDED.robot_webhook",
                TenantSchema.company(), b.channel(), b.externalChatId(), b.projectId(), b.boundBy(),
                PgTime.ts(b.createdAt()), PgTime.ts(b.updatedAt()), b.robotWebhook());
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
}
