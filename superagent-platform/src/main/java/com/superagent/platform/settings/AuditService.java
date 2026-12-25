package com.superagent.platform.settings;

import com.superagent.core.audit.AuditContext;
import com.superagent.core.audit.AuditEvent;
import com.superagent.core.audit.AuditEventStore;
import com.superagent.core.audit.AuditQuery;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The company's audit trail: security-relevant actions (settings changed, sign-in configuration changed, people
 * signing in) are recorded here and listed back for administrators. Writing never fails the action it records —
 * a broken audit write is logged and dropped.
 */
@Service
public class AuditService implements AuditRecorder {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private static final int VALUE_CHARS = 500;
    private static final int MAX_SIZE = 200;
    /** An export is bounded too: a company's whole trail can be large, and nobody wants it in one request. */
    private static final int MAX_EXPORT = 10_000;
    /** A field whose name says it could carry a secret: its values are never written down, whatever the caller passed. */
    private static final Pattern SECRET_FIELD =
            Pattern.compile("(?i).*(key|token|secret|password|credential|authorization).*");

    private final AuditEventStore store;
    private UserStore users; // optional: only to put a readable name beside the actor's id

    public AuditService(AuditEventStore store) {
        this.store = store;
    }

    @Autowired(required = false)
    void setUsers(UserStore users) {
        this.users = users;
    }

    /** A settings item changed: {@code group} is the page it belongs to, {@code field} the item, old against new. */
    public void recordChange(String actor, String group, String field, Object before, Object after) {
        if (after == null) {
            return;
        }
        String old = before == null ? "" : String.valueOf(before);
        String now = String.valueOf(after);
        if (old.equals(now)) {
            return;
        }
        record(actor, "login".equals(group) ? "login.update" : "settings.update", "setting", field, null,
                AuditEvent.SUCCESS, "group=" + group + "; " + shown(field, old) + " → " + shown(field, now));
    }

    /** Someone signed in or was refused: {@code method} is how (password, phone, sso). */
    public void recordLogin(String userId, String loginName, String method, boolean ok, String reason) {
        String detail = reason == null || reason.isBlank() ? "method=" + method : "method=" + method + "; " + reason;
        recordWith(userId, loginName, "auth.login", "user", userId, loginName,
                ok ? AuditEvent.SUCCESS : AuditEvent.FAILURE, detail);
    }

    public void record(String actor, String action, String targetType, String targetId, String detail) {
        record(actor, action, targetType, targetId, null, AuditEvent.SUCCESS, detail);
    }

    /** {@link AuditRecorder}: a successful action, with the target's name when the caller knows it. */
    @Override
    public void record(String actor, String action, String targetType, String targetId, String targetName,
                       String detail) {
        record(actor, action, targetType, targetId, targetName, AuditEvent.SUCCESS, detail);
    }

    public void record(String actor, String action, String targetType, String targetId, String targetName,
                       String result, String detail) {
        recordWith(actor, nameOf(actor), action, targetType, targetId, targetName, result, detail);
    }

    @Override
    public void recordOutcome(String actor, String action, String targetType, String targetId, String targetName,
                              String result, String detail) {
        record(actor, action, targetType, targetId, targetName, result, detail);
    }

    @Override
    public void recordOutcome(String actor, String action, String targetType, String targetId, String targetName,
                              String result, String detail, String agentId) {
        recordWith(actor, nameOf(actor), action, targetType, targetId, targetName, result, detail, agentId);
    }

    private void recordWith(String actor, String actorName, String action, String targetType, String targetId,
                            String targetName, String result, String detail) {
        recordWith(actor, actorName, action, targetType, targetId, targetName, result, detail, null);
    }

    private void recordWith(String actor, String actorName, String action, String targetType, String targetId,
                            String targetName, String result, String detail, String agentId) {
        AuditContext.Origin origin = AuditContext.current();
        write(new AuditEvent(UUID.randomUUID().toString(), actor, actorName, AuditEvent.USER, action, targetType,
                targetId, targetName, result, origin == null ? null : origin.ip(),
                origin == null ? null : origin.userAgent(), detail, Instant.now(), agentId));
    }

    private void write(AuditEvent event) {
        try {
            store.append(event);
            log.debug("audit {} by {}: {} {}", event.action(), event.actor(), event.targetType(), event.targetId());
        } catch (RuntimeException e) {
            log.warn("audit write failed ({} by {}, {}): {}", event.action(), event.actor(), event.targetType(), e.toString());
        }
    }

    /** Newest first; {@code person} limits it to one person's own events (a member's view of their sign-ins). */
    public AuditEventStore.AuditPage list(List<String> actions, String person, Instant from, Instant to, int page, int size) {
        return store.query(new AuditQuery(actions, person, from, to, Math.max(1, page), Math.min(Math.max(1, size), MAX_SIZE)));
    }

    /** Up to {@code limit} events for an administrator's export (CSV/JSON), newest first. */
    public List<AuditEvent> export(List<String> actions, String person, Instant from, Instant to, int limit) {
        return store.export(new AuditQuery(actions, person, from, to, 1, limit),
                Math.min(Math.max(1, limit), MAX_EXPORT));
    }

    /** Retention: drops events older than {@code cutoff} and returns how many went. */
    public int pruneBefore(Instant cutoff) {
        return store.deleteBefore(cutoff);
    }

    private String nameOf(String userId) {
        if (users == null || userId == null || userId.isBlank()) {
            return null;
        }
        try {
            return users.findById(userId).map(u -> u.displayName() == null || u.displayName().isBlank()
                    ? u.username() : u.displayName()).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** What may be kept and logged: a secret-looking field's value is marked, not copied; booleans stay readable. */
    private static String shown(String field, String value) {
        boolean booleanish = "true".equals(value) || "false".equals(value) || value.isEmpty();
        return SECRET_FIELD.matcher(field).matches() && !booleanish ? "[redacted]" : clip(value);
    }

    private static String clip(String v) {
        return v.length() <= VALUE_CHARS ? v : v.substring(0, VALUE_CHARS);
    }
}
