package com.superagent.event.channel;

import com.superagent.core.channel.ChannelOutboxMessage;
import com.superagent.core.channel.ChannelOutboxStore;
import com.superagent.core.notify.NotificationLog;
import com.superagent.core.notify.NotificationLogStore;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * A channel told us the recipient read a message we posted: the outgoing row is found by the channel's message id, and
 * the notification it carried is marked read. Only notifications carry that link; an ordinary reply has none.
 */
@Service
public class ChannelReceiptService {

    static final String NOTIF_PREFIX = "notif:";

    private final ChannelOutboxStore outbox;
    private final NotificationLogStore notificationLog;

    public ChannelReceiptService(ChannelOutboxStore outbox, NotificationLogStore notificationLog) {
        this.outbox = outbox;
        this.notificationLog = notificationLog;
    }

    /** Marks the notifications behind these channel message ids as read; returns how many changed. */
    public int read(String channel, List<String> messageIds) {
        if (messageIds == null) {
            return 0;
        }
        int marked = 0;
        for (String messageId : messageIds) {
            if (messageId == null || messageId.isBlank()) {
                continue;
            }
            Optional<ChannelOutboxMessage> message = outbox.findByExternal(channel, messageId);
            if (message.isEmpty()) {
                continue;
            }
            String key = message.get().idempotencyKey();
            if (key == null || !key.startsWith(NOTIF_PREFIX)) {
                continue;
            }
            String logId = key.substring(NOTIF_PREFIX.length());
            Optional<NotificationLog> row = notificationLog.find(logId);
            if (row.isPresent() && !NotificationLog.READ.equals(row.get().status())) {
                notificationLog.save(row.get().read());
                marked++;
            }
        }
        return marked;
    }
}
