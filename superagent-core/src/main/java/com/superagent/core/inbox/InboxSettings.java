package com.superagent.core.inbox;

import java.time.LocalTime;
import java.util.Locale;
import java.util.Map;

/**
 * The company's inbox settings, as an administrator sets them: how long a conversation has to stay quiet before its
 * messages are handled (a sentence still being typed is no context), when the daily digest goes out, and which
 * deterministic signals raise a message's floor.
 */
public final class InboxSettings {

    public static final String QUIET_MINUTES = "inbox.quiet-minutes";
    public static final String DIGEST_TIME = "inbox.digest-time";
    /** A private message must be at least a notice; off lets the model keep it as a record. */
    public static final String UPGRADE_NOTIFY = "inbox.upgrade-notify";
    /** A request addressed to the owner with a deadline must be at least a to-do. */
    public static final String UPGRADE_TODO = "inbox.upgrade-todo";
    /** How long received messages are kept; set per company by an administrator. */
    public static final String RETENTION_DAYS = "inbox.retention-days";
    /** Comma-separated words: a message containing one is filtered out. */
    public static final String BLOCKED_KEYWORDS = "inbox.blocked-keywords";
    /** Comma-separated source types (feishu, dingtalk…): messages from them are filtered out. */
    public static final String BLOCKED_SOURCES = "inbox.blocked-sources";
    /** Whether a message that clearly asks for work becomes a task proposal: off (default) or propose. */
    public static final String AUTO_TASK = "inbox.auto-task";
    /** Comma-separated words that mark a message as asking for work. */
    public static final String AUTO_TASK_KEYWORDS = "inbox.auto-task-keywords";
    /** At most this many task proposals a day per person. */
    public static final String AUTO_TASK_MAX = "inbox.auto-task-max";

    public static final int DEFAULT_QUIET_MINUTES = 30;
    public static final String DEFAULT_DIGEST_TIME = "09:00";
    public static final int DEFAULT_RETENTION_DAYS = 30;
    public static final int DEFAULT_AUTO_TASK_MAX = 5;
    public static final String DEFAULT_AUTO_TASK_KEYWORDS = "请,需要,帮忙,尽快,截止,务必,安排";

    private InboxSettings() {
    }

    /** The saved floor rules; both default on. */
    public static boolean upgradeNotify(Map<String, String> all) {
        return bool(all, UPGRADE_NOTIFY);
    }

    public static boolean upgradeTodo(Map<String, String> all) {
        return bool(all, UPGRADE_TODO);
    }

    private static boolean bool(Map<String, String> all, String key) {
        String raw = all == null ? null : all.get(key);
        return raw == null || raw.isBlank() || Boolean.parseBoolean(raw.strip());
    }

    /** Whether a message that asks for work becomes a task proposal: {@code propose}, or null when off. */
    public static String autoTaskMode(Map<String, String> all) {
        String raw = all == null ? null : all.get(AUTO_TASK);
        return raw != null && "propose".equalsIgnoreCase(raw.strip()) ? "propose" : null;
    }

    /** The words that mark a message as asking for work. */
    public static java.util.List<String> autoTaskKeywords(Map<String, String> all) {
        String raw = all == null ? null : all.get(AUTO_TASK_KEYWORDS);
        String csv = raw == null || raw.isBlank() ? DEFAULT_AUTO_TASK_KEYWORDS : raw;
        return java.util.Arrays.stream(csv.split(",")).map(String::strip)
                .filter(k -> !k.isEmpty()).distinct().toList();
    }

    /** At most this many proposals a day for one person (1–50). */
    public static int autoTaskMax(Map<String, String> all) {
        String raw = all == null ? null : all.get(AUTO_TASK_MAX);
        if (raw == null || raw.isBlank()) {
            return DEFAULT_AUTO_TASK_MAX;
        }
        try {
            int max = Integer.parseInt(raw.strip());
            return max >= 1 && max <= 50 ? max : DEFAULT_AUTO_TASK_MAX;
        } catch (NumberFormatException e) {
            return DEFAULT_AUTO_TASK_MAX;
        }
    }

    /** Why company policy filters a message out, or null when it doesn't. */    public static String blockedReason(Map<String, String> all, String source, String text) {
        if (all == null) {
            return null;
        }
        String sources = all.get(BLOCKED_SOURCES);
        if (sources != null && source != null) {
            for (String s : sources.split(",")) {
                if (!s.isBlank() && s.strip().equalsIgnoreCase(source)) {
                    return "屏蔽来源：" + source;
                }
            }
        }
        String keywords = all.get(BLOCKED_KEYWORDS);
        if (keywords != null && text != null) {
            String lower = text.toLowerCase(Locale.ROOT);
            for (String k : keywords.split(",")) {
                if (!k.isBlank() && lower.contains(k.strip().toLowerCase(Locale.ROOT))) {
                    return "屏蔽关键词：" + k.strip();
                }
            }
        }
        return null;
    }

    /** The saved quiet window; the default when unset or unreadable (1–240 minutes). */
    public static int quietMinutes(Map<String, String> all) {
        String raw = all == null ? null : all.get(QUIET_MINUTES);
        if (raw == null || raw.isBlank()) {
            return DEFAULT_QUIET_MINUTES;
        }
        try {
            int minutes = Integer.parseInt(raw.strip());
            return minutes >= 1 && minutes <= 240 ? minutes : DEFAULT_QUIET_MINUTES;
        } catch (NumberFormatException e) {
            return DEFAULT_QUIET_MINUTES;
        }
    }

    /** The saved digest time; the default when unset or unreadable. */
    public static LocalTime digestTime(Map<String, String> all) {
        String raw = all == null ? null : all.get(DIGEST_TIME);
        try {
            return raw == null || raw.isBlank() ? LocalTime.parse(DEFAULT_DIGEST_TIME) : LocalTime.parse(raw.strip());
        } catch (RuntimeException e) {
            return LocalTime.parse(DEFAULT_DIGEST_TIME);
        }
    }

    /** The saved retention; the fallback when unset or unreadable (1–3650 days). */
    public static int retentionDays(Map<String, String> all, int fallback) {
        String raw = all == null ? null : all.get(RETENTION_DAYS);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int days = Integer.parseInt(raw.strip());
            return days >= 1 && days <= 3650 ? days : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** What an administrator typed; throws for anything outside 1–3650. */
    public static int checkRetentionDays(Integer days) {
        if (days == null || days < 1 || days > 3650) {
            throw new IllegalArgumentException("保留天数要在 1 到 3650 之间");
        }
        return days;
    }

    /** {@code hh:mm} as an administrator types it; null for blank; throws for anything else. */
    public static String checkDigestTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalTime.parse(raw.strip()).toString();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("每日汇总时间要写成 HH:mm，比如 09:00");
        }
    }
}
