package com.superagent.event.channel;

import com.superagent.core.channel.ChannelHealth;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationPublisher;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChannelAlertDetectorTest {

    private final ChannelHealthService health = mock(ChannelHealthService.class);
    private final NotificationPublisher publisher = mock(NotificationPublisher.class);
    private final ChannelAlertDetector detector = new ChannelAlertDetector(health, null, null);

    @Test
    void anErroredConnectionAndSendsThatAllFailRaiseAlerts() {
        when(health.all()).thenReturn(List.of(h("feishu", "error", 10, 2)), List.of(h("feishu", "error", 10, 6)));

        TenantContext.run("acme", () -> detector.check(publisher));
        TenantContext.run("acme", () -> detector.check(publisher));

        ArgumentCaptor<NotificationMessage> sent = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(publisher, times(3)).publish(sent.capture());
        assertThat(sent.getAllValues()).extracting(NotificationMessage::fingerprint)
                .containsExactly("channel:feishu:down", "channel:feishu:down", "channel:feishu:send");
    }

    @Test
    void aConnectedChannelThatSendsAgainIsResolved() {
        when(health.all()).thenReturn(List.of(h("feishu", "connected", 10, 6)), List.of(h("feishu", "connected", 12, 6)));

        TenantContext.run("acme", () -> detector.check(publisher));
        TenantContext.run("acme", () -> detector.check(publisher));

        verify(publisher, times(2)).resolve(eq("channel:feishu:down"), anyString());
        verify(publisher).resolve(eq("channel:feishu:send"), anyString());
    }

    private static ChannelHealth h(String channel, String status, long outbound, long failures) {
        return new ChannelHealth(channel, status, "app secret wrong", null, null, 0, outbound, failures, 0,
                Instant.now());
    }
}
