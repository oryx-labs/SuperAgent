package com.superagent.storage.jdbc;

import com.superagent.core.chat.LiveEventRow;
import com.superagent.core.chat.LiveTurnRow;
import com.superagent.core.chat.LiveTurnNotifier;
import com.superagent.core.chat.LiveTurnStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Live turns in {@code live_turn} / {@code live_event}: the company running a turn owns its rows (RLS), and every
 * write that changes what a watcher should see sends {@code NOTIFY live_turn} with the session id, so watchers on
 * other routers wake at once (they poll as a fallback).
 */
public class PgLiveTurnStore implements LiveTurnStore {

    private static final String NOTIFY = "SELECT pg_notify('live_turn', ?)";

    private final JdbcTemplate jdbc;

    public PgLiveTurnStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<LiveTurnRow> mapper = (rs, n) -> new LiveTurnRow(
            rs.getString("session_id"),
            rs.getString("agent_id"),
            rs.getString("owner_node"),
            rs.getString("user_id"),
            rs.getString("by_name"),
            rs.getString("state"),
            rs.getString("text"),
            rs.getString("activity"),
            PgTime.instant(rs, "started_at"),
            PgTime.instant(rs, "updated_at"));

    @Override
    public void start(LiveTurnRow row) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM live_event WHERE company_id = ? AND session_id = ?", company, row.sessionId());
        jdbc.update("""
                INSERT INTO live_turn (company_id, session_id, agent_id, owner_node, user_id, by_name, state, text,
                  activity, started_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, session_id) DO UPDATE SET agent_id = EXCLUDED.agent_id,
                  owner_node = EXCLUDED.owner_node, user_id = EXCLUDED.user_id, by_name = EXCLUDED.by_name,
                  state = EXCLUDED.state, text = EXCLUDED.text, activity = EXCLUDED.activity,
                  started_at = EXCLUDED.started_at, updated_at = EXCLUDED.updated_at
                """, company, row.sessionId(), nn(row.agentId()), row.ownerNode(), nn(row.userId()), nn(row.byName()),
                row.state() == null ? LiveTurnRow.RUNNING : row.state(), nn(row.text()), row.activity(),
                PgTime.ts(row.startedAt()), PgTime.ts(row.updatedAt()));
        notify(row.sessionId());
    }

    @Override
    public void append(String sessionId, List<LiveEventRow> events, String text, String activity, Instant now) {
        String company = TenantSchema.company();
        for (LiveEventRow e : events) {
            jdbc.update("INSERT INTO live_event (company_id, session_id, seq, type, payload, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, session_id, seq) DO UPDATE "
                            + "SET type = EXCLUDED.type, payload = EXCLUDED.payload",
                    company, sessionId, e.seq(), e.type(), e.payload() == null ? null : trim(e.payload()),
                    PgTime.ts(now));
        }
        if (!events.isEmpty()) {
            jdbc.update("UPDATE live_turn SET text = ?, updated_at = ? WHERE company_id = ? AND session_id = ?",
                    nn(text), PgTime.ts(now), company, sessionId);
        }
        String act = activity == null || activity.length() <= 255 ? activity : activity.substring(0, 255);
        jdbc.update("UPDATE live_turn SET activity = COALESCE(?, activity), updated_at = ? "
                        + "WHERE company_id = ? AND session_id = ? AND state = ?",
                act, PgTime.ts(now), company, sessionId, LiveTurnRow.RUNNING);
        notify(sessionId);
    }

    @Override
    public void finish(String sessionId, String state, Instant now) {
        jdbc.update("UPDATE live_turn SET state = ?, updated_at = ? WHERE company_id = ? AND session_id = ?",
                state, PgTime.ts(now), TenantSchema.company(), sessionId);
        notify(sessionId);
    }

    @Override
    public Optional<LiveTurnRow> find(String sessionId) {
        return jdbc.query("SELECT * FROM live_turn WHERE company_id = ? AND session_id = ?", mapper,
                TenantSchema.company(), sessionId).stream().findFirst();
    }

    @Override
    public Optional<LiveTurnRow> runningBySession(String sessionId, Instant now) {
        return jdbc.query("SELECT * FROM live_turn WHERE company_id = ? AND session_id = ? AND state = ? "
                        + "AND updated_at > ?", mapper, TenantSchema.company(), sessionId, LiveTurnRow.RUNNING,
                PgTime.ts(now.minus(STALE))).stream().findFirst();
    }

    @Override
    public Optional<LiveTurnRow> runningByAgent(String agentId, Instant now) {
        return jdbc.query("SELECT * FROM live_turn WHERE company_id = ? AND agent_id = ? AND state = ? "
                        + "AND updated_at > ? ORDER BY started_at DESC LIMIT 1", mapper, TenantSchema.company(),
                agentId, LiveTurnRow.RUNNING, PgTime.ts(now.minus(STALE))).stream().findFirst();
    }

    @Override
    public List<LiveTurnRow> running(Instant now) {
        return jdbc.query("SELECT * FROM live_turn WHERE company_id = ? AND state = ? AND updated_at > ?",
                mapper, TenantSchema.company(), LiveTurnRow.RUNNING, PgTime.ts(now.minus(STALE)));
    }

    @Override
    public List<LiveEventRow> eventsAfter(String sessionId, long afterSeq) {
        return jdbc.query("SELECT seq, type, payload FROM live_event WHERE company_id = ? AND session_id = ? "
                        + "AND seq > ? ORDER BY seq", (rs, n) -> new LiveEventRow(rs.getLong("seq"),
                        rs.getString("type"), rs.getString("payload")), TenantSchema.company(), sessionId, afterSeq);
    }

    @Override
    public void cleanup(Instant before) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM live_turn WHERE company_id = ? AND updated_at < ?", company, PgTime.ts(before));
        jdbc.update("DELETE FROM live_event e WHERE e.company_id = ? AND NOT EXISTS "
                + "(SELECT 1 FROM live_turn t WHERE t.company_id = e.company_id AND t.session_id = e.session_id)",
                company);
    }

    private void notify(String sessionId) {
        // Sent on its own (autocommit): delivered on commit, before the watcher's next read. pg_notify returns void,
        // so it is run as a query, not an update.
        jdbc.query(NOTIFY, rs -> { }, sessionId);
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    /** NOTIFY payloads are limited (8000 bytes); keep an event short enough for an error or tool message. */
    private static String trim(String payload) {
        return payload.length() <= 16000 ? payload : payload.substring(0, 16000);
    }
}
