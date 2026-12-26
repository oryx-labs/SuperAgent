package com.superagent.storage.jdbc;

import com.superagent.core.chat.AgentEvent;
import com.superagent.core.chat.AgentEventType;
import com.superagent.core.chat.AgentType;
import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.ChatSession;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.chat.MessageRole;
import com.superagent.core.chat.MessageTime;
import com.superagent.core.chat.SessionStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Conversations: sessions ({@code chat_session}), their messages ({@code chat_message}) and the run events of each turn
 * ({@code agent_event}, append-only). Platform notes in the event stream carry {@code Long.MAX_VALUE} as their number,
 * so the next number skips them and polling follows the time first.
 */
public class PgChatStore implements ChatStore {

    private final JdbcTemplate jdbc;

    public PgChatStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ChatSession> sessionMapper = (rs, n) -> new ChatSession(
            rs.getString("id"),
            rs.getString("title"),
            AgentType.valueOf(rs.getString("agent_type")),
            emptyToNull(rs.getString("agent_session_id")),
            rs.getString("workspace_dir"),
            emptyToNull(rs.getString("agent_id")),
            SessionStatus.valueOf(rs.getString("status")),
            PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"),
            emptyToNull(rs.getString("model")),
            emptyToNull(rs.getString("reason")),
            rs.getInt("cli_restarts"));

    private final RowMapper<ChatMessage> messageMapper = (rs, n) -> new ChatMessage(
            rs.getString("id"),
            rs.getString("session_id"),
            MessageRole.valueOf(rs.getString("role")),
            rs.getString("content"),
            PgTime.instant(rs, "created_at"),
            emptyToNull(rs.getString("author")));

    private final RowMapper<AgentEvent> eventMapper = (rs, n) -> new AgentEvent(
            rs.getString("session_id"),
            emptyToNull(rs.getString("message_id")),
            rs.getLong("seq"),
            AgentEventType.valueOf(rs.getString("type")),
            rs.getString("payload"),
            PgTime.instant(rs, "created_at"));

    // --- sessions ---

    @Override
    public ChatSession createSession(ChatSession s) {
        jdbc.update("INSERT INTO chat_session (company_id, id, title, agent_type, agent_session_id, workspace_dir, "
                        + "agent_id, status, created_at, updated_at, model, reason, cli_restarts) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), s.id(), nn(s.title()), s.agentType().name(), nn(s.agentSessionId()),
                nn(s.workspaceDir()), nn(s.agentId()), s.status().name(), PgTime.ts(s.createdAt()),
                PgTime.ts(s.updatedAt()), nn(s.model()), nn(s.reason()), s.cliRestarts());
        return s;
    }

    @Override
    public Optional<ChatSession> findSession(String sessionId) {
        return jdbc.query("SELECT * FROM chat_session WHERE company_id = ? AND id = ?", sessionMapper,
                TenantSchema.company(), sessionId).stream().findFirst();
    }

    @Override
    public List<ChatSession> listSessions() {
        return jdbc.query("SELECT * FROM chat_session WHERE company_id = ? ORDER BY updated_at DESC",
                sessionMapper, TenantSchema.company());
    }

    @Override
    public List<ChatSession> listSessionsByAgent(String agentId) {
        return jdbc.query("SELECT * FROM chat_session WHERE company_id = ? AND agent_id = ? ORDER BY updated_at DESC",
                sessionMapper, TenantSchema.company(), agentId);
    }

    @Override
    public void updateSession(ChatSession s) {
        jdbc.update("UPDATE chat_session SET title = ?, agent_type = ?, agent_session_id = ?, status = ?, updated_at = ?, "
                        + "cli_restarts = ? WHERE company_id = ? AND id = ?",
                nn(s.title()), s.agentType().name(), nn(s.agentSessionId()), s.status().name(),
                PgTime.ts(s.updatedAt()), s.cliRestarts(), TenantSchema.company(), s.id());
    }

    // --- messages ---

    @Override
    public ChatMessage appendMessage(ChatMessage m) {
        jdbc.update("INSERT INTO chat_message (company_id, id, session_id, role, content, created_at, author) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), m.id(), m.sessionId(), m.role().name(), nn(m.content()),
                PgTime.ts(m.createdAt()), nn(m.author()));
        return m;
    }

    @Override
    public List<ChatMessage> listMessages(String sessionId) {
        return jdbc.query("SELECT * FROM chat_message WHERE company_id = ? AND session_id = ? ORDER BY created_at",
                messageMapper, TenantSchema.company(), sessionId);
    }

    @Override
    public void updateMessage(String sessionId, String messageId, String content) {
        jdbc.update("UPDATE chat_message SET content = ? WHERE company_id = ? AND id = ? AND session_id = ?",
                nn(content), TenantSchema.company(), messageId, sessionId);
    }

    @Override
    public List<MessageTime> messageTimes(String sessionId) {
        return jdbc.query("SELECT role, created_at FROM chat_message WHERE company_id = ? AND session_id = ? "
                        + "ORDER BY created_at",
                (rs, n) -> new MessageTime(MessageRole.valueOf(rs.getString("role")), PgTime.instant(rs, "created_at")),
                TenantSchema.company(), sessionId);
    }

    // --- events ---

    @Override
    public void appendEvent(AgentEvent e) {
        jdbc.update("INSERT INTO agent_event (company_id, session_id, message_id, seq, type, payload, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), e.sessionId(), nn(e.messageId()), e.seq(), e.type().name(), nn(e.payload()),
                PgTime.ts(e.createdAt()));
    }

    @Override
    public List<AgentEvent> listEvents(String sessionId) {
        return jdbc.query("SELECT * FROM agent_event WHERE company_id = ? AND session_id = ? ORDER BY created_at, seq",
                eventMapper, TenantSchema.company(), sessionId);
    }

    @Override
    public List<AgentEvent> listEvents(String sessionId, AgentEventType type) {
        return jdbc.query("SELECT * FROM agent_event WHERE company_id = ? AND session_id = ? AND type = ? "
                + "ORDER BY created_at, seq", eventMapper, TenantSchema.company(), sessionId, type.name());
    }

    @Override
    public List<AgentEvent> listEventsAfter(String sessionId, Instant afterAt, long afterSeq, int limit) {
        if (afterAt == null) {
            return jdbc.query("SELECT * FROM agent_event WHERE company_id = ? AND session_id = ? AND seq > ? "
                            + "ORDER BY created_at, seq LIMIT ?",
                    eventMapper, TenantSchema.company(), sessionId, afterSeq, limit);
        }
        // Time first, then the number: platform notes carry Long.MAX_VALUE, so a number alone could stop polling;
        // the timestamp always moves forward.
        return jdbc.query("SELECT * FROM agent_event WHERE company_id = ? AND session_id = ? "
                        + "AND (created_at > ? OR (created_at = ? AND seq > ?)) ORDER BY created_at, seq LIMIT ?",
                eventMapper, TenantSchema.company(), sessionId, PgTime.ts(afterAt), PgTime.ts(afterAt), afterSeq,
                limit);
    }

    @Override
    public long nextSeq(String sessionId) {
        Long next = jdbc.queryForObject("SELECT COALESCE(MAX(seq), 0) + 1 FROM agent_event "
                        + "WHERE company_id = ? AND session_id = ? AND seq < 9223372036854775807",
                Long.class, TenantSchema.company(), sessionId);
        return next == null ? 1 : next;
    }

    @Override
    public List<AgentEvent> listEventsBefore(String sessionId, long beforeSeq, int limit) {
        // The newest rows before the mark, then turned back into chronological order.
        return jdbc.query("SELECT * FROM (SELECT * FROM agent_event WHERE company_id = ? AND session_id = ? AND seq < ? "
                        + "ORDER BY seq DESC LIMIT ?) recent ORDER BY seq",
                eventMapper, TenantSchema.company(), sessionId, beforeSeq, limit);
    }

    @Override
    public List<AgentEvent> listEventsBeforeUnbounded(String sessionId, long beforeSeq) {
        return jdbc.query("SELECT * FROM agent_event WHERE company_id = ? AND session_id = ? AND seq < ? ORDER BY seq",
                eventMapper, TenantSchema.company(), sessionId, beforeSeq);
    }

    @Override
    public long countEvents(String sessionId) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM agent_event WHERE company_id = ? AND session_id = ?",
                Long.class, TenantSchema.company(), sessionId);
        return n == null ? 0 : n;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** Also drops NUL: CLI output can carry it (a tool reading a binary file) and PostgreSQL text refuses it. */
    private static String nn(String value) {
        return value == null ? "" : value.indexOf('\0') < 0 ? value : value.replace("\0", "");
    }
}
