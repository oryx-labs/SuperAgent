package com.superagent.notify;

import com.superagent.core.notify.InboundToken;
import com.superagent.core.notify.InboundTokenStore;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.core.notify.NotificationStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Alertmanager and flat pushes: what becomes a notification, and which token lets a push through. */
class AlertInboundServiceTest {

    private static final String COMPANY = "acme";

    private final FakeTokens tokens = new FakeTokens();
    private final List<Notification> saved = new ArrayList<>();
    private final NotificationStore store = mock(NotificationStore.class);
    private final AlertInboundService service;

    AlertInboundServiceTest() {
        when(store.routes()).thenReturn(List.of());
        when(store.channels()).thenReturn(List.of());
        when(store.silences()).thenReturn(List.of());
        when(store.deliveriesOf(anyString())).thenReturn(List.of());
        when(store.findFiring(anyString())).thenReturn(Optional.empty());
        doAnswer(i -> {
            saved.add(i.getArgument(0));
            return null;
        }).when(store).saveNotification(any());
        NotifyService notify = new NotifyService(store, List.of(), mock(NotifySecrets.class),
                mock(UserStore.class), mock(com.superagent.core.org.OrgStore.class), new NotifyProperties());
        service = new AlertInboundService(tokens, notify);
    }

    private String token() {
        return TenantContext.call(COMPANY, () -> service.create("prom", "admin")).secret();
    }

    @Test
    void anAlertmanagerPushBecomesAnAlertWithItsLabelsAndSeverity() {
        AlertInboundService.Accepted accepted = service.accept(token(), """
                {"version":"4","status":"firing","alerts":[
                  {"status":"firing",
                   "labels":{"alertname":"DiskFull","severity":"critical","env":"prod"},
                   "annotations":{"summary":"磁盘快满","description":"/data 95%","runbook_url":"https://runbook/1"},
                   "fingerprint":"abc123"}]}""").orElseThrow();

        assertThat(accepted.alerts()).isEqualTo(1);
        Notification n = saved.get(0);
        assertThat(n.kind()).isEqualTo(NotificationKind.ALERT);
        assertThat(n.source()).isEqualTo("alertmanager");
        assertThat(n.severity()).isEqualTo(NotificationSeverity.CRITICAL);
        assertThat(n.title()).isEqualTo("磁盘快满");
        assertThat(n.body()).isEqualTo("/data 95%");
        assertThat(n.link()).isEqualTo("https://runbook/1");
        assertThat(n.fingerprint()).isEqualTo("abc123");
        assertThat(n.labels()).containsEntry("env", "prod").containsEntry("alertname", "DiskFull");
    }

    @Test
    void aResolvedReportClosesTheOpenAlert() {
        Notification open = new Notification("n1", NotificationKind.ALERT, "alertmanager",
                NotificationSeverity.MAJOR, "DiskFull", "", null, Map.of(), "abc123", NotificationStatus.FIRING,
                null, true, 3, Instant.now().minusSeconds(600), Instant.now().minusSeconds(60), null);
        when(store.findFiring("abc123")).thenReturn(Optional.of(open));

        service.accept(token(), """
                {"status":"resolved","alerts":[{"status":"resolved","fingerprint":"abc123",
                 "labels":{"alertname":"DiskFull"},"annotations":{"summary":"DiskFull","description":"恢复"}}]}""");

        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).status()).isEqualTo(NotificationStatus.RESOLVED);
        assertThat(saved.get(0).body()).isEqualTo("恢复");
    }

    @Test
    void anUnknownOrDisabledTokenIsRefused() {
        assertThat(service.accept("nia_nothing", "{}")).isEmpty();

        String token = token();
        String id = tokens.byHash(AlertInboundService.hash(token)).orElseThrow().id();
        TenantContext.run(COMPANY, () -> service.update(id, null, true));
        assertThat(service.accept(token, "{}")).isEmpty();
    }

    @Test
    void aFlatPushWithoutAFingerprintIsTheSameAlertEachTime() {
        String source = """
                {"title":"厨房报警","body":"烟很大","severity":"warning","source":"grafana","labels":{"room":"kitchen"}}""";
        service.accept(token(), source);
        service.accept(token(), source);

        assertThat(saved).hasSize(2);
        assertThat(saved.get(0).severity()).isEqualTo(NotificationSeverity.MINOR);
        assertThat(saved.get(1).severity()).isEqualTo(NotificationSeverity.MINOR);
        assertThat(saved.get(1).source()).isEqualTo("grafana");
        assertThat(saved.get(0).fingerprint()).startsWith("in").isNotBlank()
                .isEqualTo(saved.get(1).fingerprint());
    }

    /** The platform table, in memory: a hash names its token and company. */
    private static final class FakeTokens implements InboundTokenStore {

        private final Map<String, InboundToken> byId = new ConcurrentHashMap<>();

        @Override
        public void create(InboundToken token) {
            byId.put(token.id(), token);
        }

        @Override
        public Optional<InboundToken> find(String id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public Optional<InboundToken> byHash(String hash) {
            return byId.values().stream().filter(t -> t.tokenHash().equals(hash)).findFirst();
        }

        @Override
        public List<InboundToken> byCompany(String companyId) {
            return byId.values().stream().filter(t -> t.companyId().equals(companyId))
                    .sorted(Comparator.comparing(InboundToken::createdAt)).toList();
        }

        @Override
        public void update(InboundToken token) {
            byId.put(token.id(), token);
        }

        @Override
        public void delete(String id) {
            byId.remove(id);
        }
    }
}
