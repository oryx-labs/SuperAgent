package com.superagent.notify;

import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;

/** How one notification reads in a chat, a text message or a webhook body. The channel decides the wrapping. */
final class NotifyTemplate {

    private NotifyTemplate() {
    }

    static String headline(Notification n) {
        if (n.status() == NotificationStatus.RESOLVED) {
            return "已恢复：" + n.title();
        }
        return n.title();
    }

    /** The severity as a short prefix in the company's language; empty for routine notices. */
    static String severityTag(NotificationSeverity severity) {
        return switch (severity) {
            case CRITICAL -> "【严重】";
            case MAJOR -> "【重要】";
            case MINOR -> "【注意】";
            case INFO -> "";
        };
    }

    static String text(Notification n) {
        StringBuilder sb = new StringBuilder(severityTag(n.severity())).append(headline(n));
        if (n.body() != null && !n.body().isBlank()) {
            sb.append('\n').append(n.body());
        }
        if (n.link() != null && !n.link().isBlank()) {
            sb.append('\n').append(n.link());
        }
        if (n.status() == NotificationStatus.RESOLVED) {
            sb.append("\n（这条告警已恢复）");
        } else if (n.count() > 1) {
            sb.append("\n（第 ").append(n.count()).append(" 次）");
        }
        return sb.toString();
    }

    /** Short enough for a text message: who, what, where to look. */
    static String sms(Notification n, int limit) {
        String s = severityTag(n.severity()) + headline(n);
        if (n.link() != null && !n.link().isBlank()) {
            s += " " + n.link();
        }
        return s.length() > limit ? s.substring(0, Math.max(0, limit - 1)) + "…" : s;
    }
}
