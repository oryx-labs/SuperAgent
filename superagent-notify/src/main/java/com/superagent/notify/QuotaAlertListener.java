package com.superagent.notify;

import com.superagent.core.notice.NoticeEvents;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationPublisher;
import com.superagent.core.notify.NotificationSeverity;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * The monthly quota is already shown on the to-do page by NoticeService; this only tells the external channels,
 * so the user hears once, not twice.
 */
@Component
public class QuotaAlertListener {

    private final NotificationPublisher publisher;

    public QuotaAlertListener(NotificationPublisher publisher) {
        this.publisher = publisher;
    }

    @EventListener
    public void onQuota(NoticeEvents.QuotaReached e) {
        String title = String.format(Locale.ROOT, "本月额度已用 %d%%（$%.2f / $%.2f）",
                e.percent(), e.used(), e.limit());
        String body = e.percent() >= 100
                ? "新对话和新任务暂停，" + e.resetsOn() + " 恢复；在跑的会跑完。"
                : "到「我的用量」看折线；" + e.resetsOn() + " 重置。";
        publisher.publish(NotificationMessage
                .notice("quota", e.percent() >= 100 ? NotificationSeverity.CRITICAL : NotificationSeverity.MINOR,
                        title, body, "quota:" + e.owner() + ":" + e.resetsOn() + ":" + e.percent())
                .withRecipient(e.owner())
                .withInapp(false));
    }
}
