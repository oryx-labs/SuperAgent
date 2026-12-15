package com.superagent.notify;

import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Who a mail goes to: the person's own address when it is known, else the channel's defaults. */
class EmailChannelTest {

    @Test
    void usesTheRecipientsAddressAndTheConfiguredSender() throws Exception {
        UserStore users = mock(UserStore.class);
        User user = mock(User.class);
        when(user.email()).thenReturn("ada@example.com");
        when(users.findById("u1")).thenReturn(Optional.of(user));
        List<String> sentTo = new ArrayList<>();
        List<String> senders = new ArrayList<>();
        EmailChannel channel = new EmailChannel(users, (cfg, from, to, subject, text) -> {
            senders.add(from);
            sentTo.addAll(to);
        });

        channel.send(channel(), notification("u1"),
                "{\"host\":\"smtp.example.com\",\"from\":\"bot@example.com\"}", "");

        assertThat(senders).containsExactly("bot@example.com");
        assertThat(sentTo).containsExactly("ada@example.com");
    }

    @Test
    void fallsBackToTheChannelsDefaultRecipients() throws Exception {
        UserStore users = mock(UserStore.class);
        List<String> sentTo = new ArrayList<>();
        EmailChannel channel = new EmailChannel(users, (cfg, from, to, subject, text) -> sentTo.addAll(to));

        channel.send(new ChannelInstance("c1", ChannelType.EMAIL, "ops", "ops@example.com, oncall@example.com", true,
                        null, NotificationSeverity.INFO, 0, null, null, Instant.now()),
                notification(null), "{\"host\":\"smtp.example.com\",\"from\":\"bot@example.com\"}", "");

        assertThat(sentTo).containsExactly("ops@example.com", "oncall@example.com");
    }

    private static ChannelInstance channel() {
        return new ChannelInstance("c1", ChannelType.EMAIL, "ops", "fallback@example.com", true, null,
                NotificationSeverity.INFO, 0, null, null, Instant.now());
    }

    private static Notification notification(String recipient) {
        Instant now = Instant.now();
        return new Notification("n1", NotificationKind.ALERT, "test", NotificationSeverity.MAJOR, "标题", "正文",
                null, Map.of(), "fp", NotificationStatus.FIRING, recipient, false, 1, now, now, null);
    }
}
