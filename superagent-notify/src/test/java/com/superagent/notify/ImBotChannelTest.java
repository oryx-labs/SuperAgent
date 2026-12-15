package com.superagent.notify;

import com.superagent.core.net.EgressDeniedException;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A group robot is an outbound HTTP client too: it may not be pointed at the server's own network. */
class ImBotChannelTest {

    @Test
    void refusesALoopbackTargetBeforeAnyRequest() {
        ImBotChannel channel = new ImBotChannel();
        Instant now = Instant.now();
        ChannelInstance instance = new ChannelInstance("c1", ChannelType.IM_BOT, "bot", "http://127.0.0.1:8080/hook",
                true, null, NotificationSeverity.INFO, 0, null, null, now);
        Notification notification = new Notification("n1", NotificationKind.ALERT, "test",
                NotificationSeverity.MAJOR, "标题", "正文", null, Map.of(), "fp", NotificationStatus.FIRING, null,
                false, 1, now, now, null);

        assertThatThrownBy(() -> channel.send(instance, notification, "{\"platform\":\"feishu\"}", ""))
                .isInstanceOf(EgressDeniedException.class);
    }
}
