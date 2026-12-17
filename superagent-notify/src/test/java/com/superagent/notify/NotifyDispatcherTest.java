package com.superagent.notify;

import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.DeliveryState;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationRoute;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A route's grouping window: everything due in it goes out as one message. */
class NotifyDispatcherTest {

    @TempDir
    Path dir;

    private final NotifyServiceTest.FakeStore store = new NotifyServiceTest.FakeStore();
    private final List<Notification> sent = new CopyOnWriteArrayList<>();
    private NotifyService service;
    private NotifyDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        UserStore users = mock(UserStore.class);
        User admin = mock(User.class);
        when(admin.id()).thenReturn("admin");
        when(admin.enabled()).thenReturn(true);
        when(admin.isAdmin()).thenReturn(true);
        when(users.listUsers()).thenReturn(List.of(admin));

        NotifyChannel webhook = new NotifyChannel() {
            @Override
            public ChannelType type() {
                return ChannelType.WEBHOOK;
            }

            @Override
            public void send(ChannelInstance channel, Notification notification, String config, String target) {
                sent.add(notification);
            }
        };
        NotifyProperties props = new NotifyProperties();
        service = new NotifyService(store, List.of(webhook),
                new NotifySecrets(new SecretCipher("", dir.resolve("secret.key").toString())), users,
                mock(com.superagent.core.org.OrgStore.class), props);
        dispatcher = new NotifyDispatcher(service, store, props, mock(CompanyStore.class));
    }

    @Test
    void everythingInOneWindowGoesOutAsOneDigest() {
        Instant now = Instant.now();
        store.saveChannel(new ChannelInstance("c1", ChannelType.WEBHOOK, "hook", "https://example.com", true, null,
                NotificationSeverity.INFO, 0, null, null, now));
        store.saveRoute(new NotificationRoute("r1", "窗口", null, null, NotificationSeverity.INFO, Map.of(), true,
                List.of("c1"), 0, 60, now));

        Notification first = service.record(alert("fp-a", "A").withInapp(false));
        Notification second = service.record(alert("fp-b", "B").withInapp(false));
        Instant due = store.deliveriesOf(first.id()).get(0).nextAt().plusSeconds(1);

        TenantContext.run("acme", () -> dispatcher.drain(due));

        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).title()).contains("2");
        assertThat(sent.get(0).body()).contains("标题 A").contains("标题 B");
        assertThat(store.deliveriesOf(first.id()).get(0).state()).isEqualTo(DeliveryState.SENT);
        assertThat(store.deliveriesOf(second.id()).get(0).state()).isEqualTo(DeliveryState.SENT);
    }

    private static NotificationMessage alert(String fingerprint, String title) {
        return NotificationMessage.alert("test", NotificationSeverity.MAJOR, "标题 " + title, "正文", fingerprint);
    }
}
