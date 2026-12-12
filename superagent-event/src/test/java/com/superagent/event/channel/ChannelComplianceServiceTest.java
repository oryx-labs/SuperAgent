package com.superagent.event.channel;

import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxEventStore;
import com.superagent.core.inbox.InboxSettings;
import com.superagent.core.settings.SystemSettingStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Retention is a per-company setting; an export always leaves an audit event and refuses a backwards range. */
class ChannelComplianceServiceTest {

    private final Map<String, String> settings = new HashMap<>();
    private final SystemSettingStore store = new SystemSettingStore() {
        @Override public Map<String, String> all() { return new HashMap<>(settings); }
        @Override public void put(String key, String value) { settings.put(key, value); }
    };

    private final List<String> audited = new ArrayList<>();
    private final AuditRecorder audit = (actor, action, type, id, name, detail) ->
            audited.add(action + ":" + detail);

    private final InboxEventStore events = new InboxEventStore() {
        @Override public boolean insertIfAbsent(InboxEvent e) { return false; }
        @Override public void update(InboxEvent e) { }
        @Override public List<InboxEvent> pending(String owner, EventPriority p, int limit) { return List.of(); }
        @Override public List<InboxEvent> recent(String owner, int limit) { return List.of(); }
        @Override public List<InboxEvent> deliverable(String owner, Instant after, String afterId, int limit) {
            return List.of();
        }
        @Override public List<InboxEvent> deliverableProject(String projectId, Instant after, String afterId, int limit) {
            return List.of();
        }
        @Override public List<InboxEvent> export(Instant from, Instant to, String owner, int limit) {
            return List.of();
        }
        @Override public Optional<InboxEvent> findEvent(String id) { return Optional.empty(); }
        @Override public List<InboxEvent> findByExternal(String source, String externalId) { return List.of(); }
        @Override public int deleteBefore(Instant cutoff) { return 0; }
    };

    private final ChannelComplianceService compliance = new ChannelComplianceService(events, store);

    @Test
    void retentionDefaultsAndIsSavedPerCompany() {
        assertThat(compliance.retentionDays()).isEqualTo(InboxSettings.DEFAULT_RETENTION_DAYS);
        compliance.setAudit(audit);

        assertThat(compliance.setRetentionDays(90, "u1")).isEqualTo(90);

        assertThat(compliance.retentionDays()).isEqualTo(90);
        assertThat(settings).containsEntry(InboxSettings.RETENTION_DAYS, "90");
        assertThat(audited).anyMatch(a -> a.startsWith("channel.retention"));
        assertThatThrownBy(() -> compliance.setRetentionDays(0, "u1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anExportIsRecordedWhoeverAsked() {
        compliance.setAudit(audit);
        Instant from = Instant.parse("2020-01-01T00:00:00Z");
        Instant to = Instant.parse("2020-02-01T00:00:00Z");

        assertThat(compliance.export(from, to, "u1", 100, "admin")).isEmpty();

        assertThat(audited).anyMatch(a -> a.startsWith("channel.export") && a.contains("owner=u1"));
        assertThatThrownBy(() -> compliance.export(to, from, null, 10, "admin"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
