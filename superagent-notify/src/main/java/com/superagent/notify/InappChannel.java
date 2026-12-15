package com.superagent.notify;

import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.platform.notice.NoticeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The to-do page, through {@link NoticeService}: one item per notification, settled when the alert resolves. */
@Component
public class InappChannel implements NotifyChannel {

    private final ObjectProvider<NoticeService> notices;

    public InappChannel(ObjectProvider<NoticeService> notices) {
        this.notices = notices;
    }

    @Override
    public com.superagent.core.notify.ChannelType type() {
        return com.superagent.core.notify.ChannelType.INAPP;
    }

    @Override
    public void send(ChannelInstance channel, Notification n, String config, String target) {
        NoticeService service = notices.getIfAvailable();
        if (service == null || target == null || target.isBlank()) {
            return;
        }
        String key = "notify:" + (n.fingerprint() == null || n.fingerprint().isBlank() ? n.id() : n.fingerprint());
        if (n.kind() == NotificationKind.ALERT && n.status() == NotificationStatus.RESOLVED) {
            service.settle(target, key);
            return;
        }
        String body = n.body();
        if (n.severity() == NotificationSeverity.CRITICAL) {
            body = (body == null || body.isBlank() ? "" : body + "\n") + "需要尽快处理。";
        }
        service.raise(target, key, NotifyTemplate.headline(n), body, "系统", null, null);
    }
}
