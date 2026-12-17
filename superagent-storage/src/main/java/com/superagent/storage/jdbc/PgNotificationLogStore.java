package com.superagent.storage.jdbc;

import com.superagent.core.notify.NotificationLog;
import com.superagent.core.notify.NotificationLogStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;

/** One row per notification attempt, updated in place as it is sent or fails. */
public class PgNotificationLogStore implements NotificationLogStore {

    private final JdbcTemplate jdbc;

    public PgNotificationLogStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<NotificationLog> mapper = (rs, i) -> new NotificationLog(rs.getString("id"),
            rs.getString("owner"), rs.getString("channel"), rs.getString("body"), rs.getString("status"),
            rs.getString("error"), PgTime.instant(rs, "created_at"), PgTime.instant(rs, "sent_at"));

    @Override
    public void save(NotificationLog n) {
        jdbc.update("INSERT INTO notification_log (company_id, id, owner, channel, body, status, error, created_at, sent_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, id) DO UPDATE SET"
                        + " owner = EXCLUDED.owner, channel = EXCLUDED.channel, body = EXCLUDED.body,"
                        + " status = EXCLUDED.status, error = EXCLUDED.error, created_at = EXCLUDED.created_at,"
                        + " sent_at = EXCLUDED.sent_at",
                TenantSchema.company(), n.id(), n.owner(), n.channel(), n.body(), n.status(), n.error(),
                PgTime.ts(n.createdAt()), n.sentAt() == null ? null : PgTime.ts(n.sentAt()));
    }

    @Override
    public java.util.Optional<NotificationLog> find(String id) {
        List<NotificationLog> rows = jdbc.query(
                "SELECT * FROM notification_log WHERE company_id = ? AND id = ?", mapper, TenantSchema.company(), id);
        return rows.stream().findFirst();
    }

    @Override
    public List<NotificationLog> recent(String owner, int limit) {
        return jdbc.query("SELECT * FROM notification_log WHERE company_id = ? AND owner = ? ORDER BY created_at DESC LIMIT ?",
                mapper, TenantSchema.company(), owner, limit);
    }

    @Override
    public int deleteBefore(Instant cutoff) {
        return jdbc.update("DELETE FROM notification_log WHERE company_id = ? AND created_at < ?",
                TenantSchema.company(), PgTime.ts(cutoff));
    }


}
