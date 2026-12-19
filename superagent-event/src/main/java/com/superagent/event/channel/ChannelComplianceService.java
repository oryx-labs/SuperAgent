package com.superagent.event.channel;

import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxEventStore;
import com.superagent.core.inbox.InboxSettings;
import com.superagent.core.settings.SystemSettingStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/** Compliance: how long messages are kept, and an export that always leaves an audit event. */
@Service
public class ChannelComplianceService {

    public static final int MAX_EXPORT = 5000;

    private final InboxEventStore events;
    private final SystemSettingStore settings;
    /** Deploy default when the company has not saved its own; the same key as InboxService's cleanup. */
    @org.springframework.beans.factory.annotation.Value("${superagent.inbox.retention-days:30}")
    private int defaultRetentionDays = InboxSettings.DEFAULT_RETENTION_DAYS;
    private AuditRecorder audit; // null in tests

    public ChannelComplianceService(InboxEventStore events, SystemSettingStore settings) {
        this.events = events;
        this.settings = settings;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    public int retentionDays() {
        return InboxSettings.retentionDays(settings.all(), defaultRetentionDays);
    }

    public int setRetentionDays(Integer days, String actor) {
        int value = InboxSettings.checkRetentionDays(days);
        settings.put(InboxSettings.RETENTION_DAYS, String.valueOf(value));
        if (audit != null) {
            audit.record(actor, "channel.retention", "inbox", null, null, "days=" + value);
        }
        return value;
    }

    /** The rows leave the platform here, so every export is recorded whoever asked for it. */
    public List<InboxEvent> export(Instant from, Instant to, String owner, int limit, String actor) {
        if (from == null || to == null || !from.isBefore(to)) {
            throw new IllegalArgumentException("导出时间范围不对");
        }
        int size = Math.max(1, Math.min(limit, MAX_EXPORT));
        List<InboxEvent> result = events.export(from, to, owner, size);
        if (audit != null) {
            audit.record(actor, "channel.export", "inbox", null, null,
                    "from=" + from + " to=" + to + " owner=" + (owner == null || owner.isBlank() ? "*" : owner)
                            + " rows=" + result.size());
        }
        return result;
    }
}
