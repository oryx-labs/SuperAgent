package com.superagent.platform.settings;

import com.superagent.core.audit.AuditContext;
import com.superagent.core.audit.AuditEvent;
import com.superagent.core.audit.AuditEventStore;
import com.superagent.core.audit.AuditQuery;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class AuditServiceTest {

    /** Collects what would go to the table, per company, newest first. */
    private static final class RecordingStore implements AuditEventStore {
        final List<AuditEvent> rows = new ArrayList<>();

        @Override public void append(AuditEvent event) {
            rows.add(0, event);
        }

        @Override public AuditPage query(AuditQuery q) {
            List<AuditEvent> hit = rows.stream()
                    .filter(e -> q.actions().isEmpty() || q.actions().contains(e.action()))
                    .filter(e -> q.actor() == null || q.actor().equals(e.actor()))
                    .toList();
            return new AuditPage(hit, hit.size(), 1, Math.max(1, q.size()));
        }
    }

    @Test
    void recordsChangesWithTheRequestOriginAndSkipsUnchangedOrSecretValues() {
        RecordingStore store = new RecordingStore();
        AuditService service = new AuditService(store);
        AuditContext.set(new AuditContext.Origin("10.0.0.7", "JUnit"));

        TenantContext.run("acme", () -> {
            service.recordChange("u-1", "company", "company.name", "Old", "New");
            service.recordChange("u-1", "company", "company.name", "Same", "Same"); // nothing moved: not recorded
            service.recordChange("u-1", "login", "signName", "a", "b");
            service.recordChange("u-1", "login", "smsCredentials", "***", "***"); // unchanged: not recorded
            service.recordChange("u-1", "login", "smsCredentials", "unset", "***");
        });
        AuditContext.clear();

        assertThat(store.rows).hasSize(3);
        AuditEvent first = store.rows.get(2);
        assertThat(first.action()).isEqualTo("settings.update");
        assertThat(first.actor()).isEqualTo("u-1");
        assertThat(first.ip()).isEqualTo("10.0.0.7");
        assertThat(first.userAgent()).isEqualTo("JUnit");
        assertThat(first.detail()).contains("group=company").contains("Old → New");
        assertThat(store.rows).extracting(AuditEvent::action).contains("login.update");
        AuditEvent credentials = store.rows.get(0);
        assertThat(credentials.targetId()).isEqualTo("smsCredentials");
        assertThat(credentials.detail()).contains("[redacted]").doesNotContain("unset");
    }

    @Test
    void recordsSignInsWithTheirOutcome() {
        RecordingStore store = new RecordingStore();
        AuditService service = new AuditService(store);

        TenantContext.run("acme", () -> {
            service.recordLogin("u-1", "u-1", "phone", true, null);
            service.recordLogin("u-2", "u-2", "password", false, "wrong password");
        });

        assertThat(store.rows).extracting(AuditEvent::result).containsExactly(AuditEvent.FAILURE, AuditEvent.SUCCESS);
        assertThat(store.rows.get(0).detail()).isEqualTo("method=password; wrong password");
        assertThat(store.rows.get(0).action()).isEqualTo("auth.login");
    }

    @Test
    void aFailedAuditWriteIsLoggedButNeverBreaksTheAction() {
        AuditService broken = new AuditService(new AuditEventStore() {
            @Override public void append(AuditEvent event) {
                throw new IllegalStateException("table gone");
            }

            @Override public AuditPage query(AuditQuery q) {
                throw new IllegalStateException("table gone");
            }
        });

        assertThatCode(() -> {
            TenantContext.run("acme", () -> {
                broken.recordChange("u-1", "company", "company.name", "a", "b");
                broken.recordLogin("u-1", "u-1", "phone", true, null);
            });
        }).doesNotThrowAnyException();
    }

    @Test
    void aMemberOnlySeesTheirOwnEvents() {
        RecordingStore store = new RecordingStore();
        AuditService service = new AuditService(store);

        TenantContext.run("acme", () -> {
            service.recordLogin("u-1", "u-1", "phone", true, null);
            service.recordLogin("u-2", "u-2", "phone", true, null);
            service.recordChange("u-1", "company", "company.name", "a", "b");

            assertThat(service.list(List.of(), "u-1", null, null, 1, 20).items())
                    .extracting(AuditEvent::actor).containsOnly("u-1").hasSize(2);
        });
    }
}
