package com.superagent.notify;

import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.core.notify.NotifyChannelPlugin;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A channel written in code: picked by the name in its configuration, and told the same thing as a built-in one. */
class PluginChannelTest {

    private final List<String> received = new ArrayList<>();
    private final PluginChannel channel = new PluginChannel(List.of(plugin("pager", received)));

    @Test
    void sendsThroughTheNamedPlugin() throws Exception {
        channel.send(instance(), notification(), "{\"plugin\":\"pager\"}", "u1");

        assertThat(received).containsExactly("测试:pager:u1");
    }

    @Test
    void anUnknownOrMissingPluginSaysSo() {
        assertThatThrownBy(() -> channel.send(instance(), notification(), "{\"plugin\":\"nope\"}", ""))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("nope");
        assertThatThrownBy(() -> channel.send(instance(), notification(), "{}", ""))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("plugin");
    }

    private static NotifyChannelPlugin plugin(String name, List<String> received) {
        return new NotifyChannelPlugin() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public void send(ChannelInstance channel, Notification notification, String config, String target) {
                received.add(notification.title() + ":" + name + ":" + target);
            }
        };
    }

    private static ChannelInstance instance() {
        return new ChannelInstance("c1", ChannelType.PLUGIN, "pager", null, true, null,
                NotificationSeverity.INFO, 0, null, null, Instant.now());
    }

    private static Notification notification() {
        Instant now = Instant.now();
        return new Notification("n1", NotificationKind.ALERT, "test", NotificationSeverity.MAJOR, "测试", "正文",
                null, Map.of(), "fp", NotificationStatus.FIRING, null, false, 1, now, now, null);
    }
}
