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
    /** How long event clusters, their decisions and links are kept; 0 keeps them forever. */
    public static final String CLUSTER_RETENTION_DAYS = "inbox.cluster-retention-days";
    /** How long channel notification attempts are kept; 0 keeps them forever. */
    public static final String NOTIFICATION_RETENTION_DAYS = "inbox.notification-retention-days";
    /** Whether the daily digest is pushed to the owner's channels at digest time; off by default. */
    public static final String DIGEST_PUSH = "inbox.digest-push";
    /** Whether a project owner is nudged about a project event that has been sitting untouched; on by default. */
    public static final String PROJECT_NUDGE = "inbox.project-nudge";
    /** How many hours without activity before the project owner is nudged (default 24). */
    public static final String PROJECT_NUDGE_HOURS = "inbox.project-nudge-hours";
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
    /** At most this many task proposals a day for one project (1–50). */
    public static final String AUTO_TASK_PROJECT_MAX = "inbox.auto-task-project-max";
    /** Comma-separated sources the auto-task rule applies to; blank means every channel. */
    public static final String AUTO_TASK_SOURCES = "inbox.auto-task-sources";
    /** Comma-separated words that mean the work reaches outside or destroys something: those only get proposed. */
    public static final String AUTO_TASK_RISK = "inbox.auto-task-risk";
    /** Comma-separated names whose messages are at least important. */
    public static final String IMPORTANT_PEOPLE = "inbox.important-people";
    /** Comma-separated urgent words; blank uses the built-in list. */
    public static final String URGENT_WORDS = "inbox.urgent-words";
    /** Do-not-disturb window, HH:mm; notifications inside it are deferred to the end. Blank or equal means none. */
    public static final String DND_START = "inbox.dnd-start";
    public static final String DND_END = "inbox.dnd-end";
    /** Decisions below this confidence fall back to the priority floor (0–1; 0 means no threshold). */
    public static final String ACTION_THRESHOLD = "inbox.action-threshold";
    /** At most this many notifications pushed per person per hour; 0 means no cap. */
    public static final String NOTIFY_PER_HOUR = "inbox.notify-per-hour";
    /** Let a model decide clusters the rules leave open (off by default: it spends tokens). */
    public static final String MODEL_DECIDE = "inbox.model-decide";
    /** How many model decisions a company may make a day; 0 means no cap. */
    public static final String MODEL_DECIDE_MAX = "inbox.model-decide-max";
    /** The model used for those decisions; blank uses the company's default model. */
    public static final String MODEL_DECIDE_MODEL = "inbox.model-decide-model";
    /** Put a message from another conversation into a recent cluster about the same named thing. */
    public static final String SEMANTIC_MERGE = "inbox.semantic-merge";
    /** How many days back a cluster may be merged into. */
    public static final String MERGE_WINDOW_DAYS = "inbox.merge-window-days";

    public static final int DEFAULT_MODEL_DECIDE_MAX = 100;
    public static final int DEFAULT_MERGE_WINDOW_DAYS = 7;

    public static final int DEFAULT_QUIET_MINUTES = 30;
    public static final String DEFAULT_DIGEST_TIME = "09:00";
    public static final int DEFAULT_RETENTION_DAYS = 30;
    public static final int DEFAULT_CLUSTER_RETENTION_DAYS = 180;
    public static final int DEFAULT_NOTIFICATION_RETENTION_DAYS = 90;
    public static final int DEFAULT_PROJECT_NUDGE_HOURS = 24;
    public static final int DEFAULT_AUTO_TASK_MAX = 5;
    public static final int DEFAULT_AUTO_TASK_PROJECT_MAX = 5;
    public static final String DEFAULT_AUTO_TASK_KEYWORDS = "请,需要,帮忙,尽快,截止,务必,安排";
    public static final java.util.List<String> DEFAULT_AUTO_TASK_RISK = java.util.List.of("发送", "发给", "通知客户",
            "发给客户", "发布", "上线", "付款", "转账", "删除", "对外");
    public static final java.util.List<String> DEFAULT_URGENT_WORDS = java.util.List.of("线上故障", "紧急", "加急",
            "今天必须", "马上", "宕机", "urgent", "asap");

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

    /** Comma-separated values, trimmed and de-duplicated. */
    public static java.util.List<String> csv(Map<String, String> all, String key) {
        String raw = all == null ? null : all.get(key);
        if (raw == null || raw.isBlank()) {
            return java.util.List.of();
        }
        return java.util.Arrays.stream(raw.split(",")).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
    }

    /** Names whose messages are at least important, lower-cased for matching. */
    public static java.util.List<String> importantPeople(Map<String, String> all) {
        return csv(all, IMPORTANT_PEOPLE).stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
    }

    /** The configured urgent words, or the built-in list when nothing is set. */
    public static java.util.List<String> urgentWords(Map<String, String> all) {
        var configured = csv(all, URGENT_WORDS);
        return configured.isEmpty() ? DEFAULT_URGENT_WORDS : configured;
    }

    /** Words that make work reach outside or destroy something: those messages only ever get proposed. */
    public static java.util.List<String> autoTaskRisk(Map<String, String> all) {
        var configured = csv(all, AUTO_TASK_RISK);
        return configured.isEmpty() ? DEFAULT_AUTO_TASK_RISK : configured;
    }

    /** Channels the auto-task rule applies to, lower-cased; empty means every channel. */
    public static java.util.List<String> autoTaskSources(Map<String, String> all) {
        return csv(all, AUTO_TASK_SOURCES).stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
    }

    /** Decisions below this confidence fall back to the priority floor; 0 means no threshold. */
    public static double actionThreshold(Map<String, String> all) {
        String raw = all == null ? null : all.get(ACTION_THRESHOLD);
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            double v = Double.parseDouble(raw.strip());
            return v >= 0 && v <= 1 ? v : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** At most this many notifications an hour per person; 0 means no cap. */
    public static int notifyPerHour(Map<String, String> all) {
        String raw = all == null ? null : all.get(NOTIFY_PER_HOUR);
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            int v = Integer.parseInt(raw.strip());
            return v >= 0 && v <= 1000 ? v : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Whether a model may decide the clusters the rules leave open; off by default, because it spends tokens. */
    public static boolean modelDecide(Map<String, String> all) {
        String raw = all == null ? null : all.get(MODEL_DECIDE);
        return raw != null && Boolean.parseBoolean(raw.strip());
    }

    /** How many model decisions a day; 0 means no cap. */
    public static int modelDecideMax(Map<String, String> all) {
        String raw = all == null ? null : all.get(MODEL_DECIDE_MAX);
        int fallback = DEFAULT_MODEL_DECIDE_MAX;
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int v = Integer.parseInt(raw.strip());
            return v >= 0 && v <= 10_000 ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** The model those decisions use; blank means the company's default model. */
    public static String modelDecideModel(Map<String, String> all) {
        String raw = all == null ? null : all.get(MODEL_DECIDE_MODEL);
        return raw == null || raw.isBlank() ? null : raw.strip();
    }

    /** Whether a message may join a nearby cluster about the same named thing; on unless turned off. */
    public static boolean semanticMerge(Map<String, String> all) {
        String raw = all == null ? null : all.get(SEMANTIC_MERGE);
        return raw == null || raw.isBlank() || Boolean.parseBoolean(raw.strip());
    }

    /** How many days back a cluster may be merged into. */
    public static int mergeWindowDays(Map<String, String> all) {
        String raw = all == null ? null : all.get(MERGE_WINDOW_DAYS);
        if (raw == null || raw.isBlank()) {
            return DEFAULT_MERGE_WINDOW_DAYS;
        }
        try {
            int v = Integer.parseInt(raw.strip());
            return v >= 1 && v <= 90 ? v : DEFAULT_MERGE_WINDOW_DAYS;
        } catch (NumberFormatException e) {
            return DEFAULT_MERGE_WINDOW_DAYS;
        }
    }

    /** Whether this moment is inside the company's do-not-disturb window. */
    public static boolean inDnd(Map<String, String> all, java.time.ZonedDateTime now) {
        java.time.LocalTime start = time(all, DND_START);
        java.time.LocalTime end = time(all, DND_END);
        if (start == null || end == null || start.equals(end)) {
            return false;
        }
        java.time.LocalTime t = now.toLocalTime();
        if (start.isBefore(end)) {
            return !t.isBefore(start) && t.isBefore(end);
        }
        return !t.isBefore(start) || t.isBefore(end); // overnight, e.g. 22:00–08:00
    }

    /** When a notification may go out: now, or the end of the do-not-disturb window. */
    public static java.time.Instant nextAllowed(Map<String, String> all, java.time.Instant now,
                                               java.time.ZoneId zone) {
        java.time.ZonedDateTime z = now.atZone(zone);
        if (!inDnd(all, z)) {
            return now;
        }
        java.time.LocalTime end = time(all, DND_END);
        java.time.ZonedDateTime candidate = z.toLocalDate().atTime(end).atZone(zone);
        if (!candidate.toInstant().isAfter(now)) {
            candidate = candidate.plusDays(1);
        }
        return candidate.toInstant();
    }

    private static java.time.LocalTime time(Map<String, String> all, String key) {
        String raw = all == null ? null : all.get(key);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return java.time.LocalTime.parse(raw.strip());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Whether a message that asks for work becomes a proposal ({@code propose}) or, with a verified sender, a task
     * ({@code create}); null when off. Nothing here bypasses the sender check in the rules themselves.
     */
    public static String autoTaskMode(Map<String, String> all) {
        String raw = all == null ? null : all.get(AUTO_TASK);
        if (raw == null) {
            return null;
        }
        String mode = raw.strip().toLowerCase(Locale.ROOT);
        return "propose".equals(mode) || "create".equals(mode) ? mode : null;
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

    /** At most this many task proposals a day for one project (1–50). */
    public static int autoTaskProjectMax(Map<String, String> all) {
        String raw = all == null ? null : all.get(AUTO_TASK_PROJECT_MAX);
        if (raw == null || raw.isBlank()) {
            return DEFAULT_AUTO_TASK_PROJECT_MAX;
        }
        try {
            int max = Integer.parseInt(raw.strip());
            return max >= 1 && max <= 50 ? max : DEFAULT_AUTO_TASK_PROJECT_MAX;
        } catch (NumberFormatException e) {
            return DEFAULT_AUTO_TASK_PROJECT_MAX;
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

    /** The saved cluster retention; 0 keeps clusters forever (default 180 days). */
    public static int clusterRetentionDays(Map<String, String> all, int fallback) {
        String raw = all == null ? null : all.get(CLUSTER_RETENTION_DAYS);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int days = Integer.parseInt(raw.strip());
            return days >= 0 && days <= 3650 ? days : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Whether the daily digest is pushed to the owner's channels (default off). */
    public static boolean digestPush(Map<String, String> all) {
        String raw = all == null ? null : all.get(DIGEST_PUSH);
        return raw != null && Boolean.parseBoolean(raw.strip());
    }

    /** Whether project owners are nudged about untouched project events (default on). */
    public static boolean projectNudge(Map<String, String> all) {
        String raw = all == null ? null : all.get(PROJECT_NUDGE);
        return raw == null || raw.isBlank() || Boolean.parseBoolean(raw.strip());
    }

    /** Hours of stillness before the nudge (1–720, default 24). */
    public static int projectNudgeHours(Map<String, String> all) {
        String raw = all == null ? null : all.get(PROJECT_NUDGE_HOURS);
        if (raw == null || raw.isBlank()) {
            return DEFAULT_PROJECT_NUDGE_HOURS;
        }
        try {
            int hours = Integer.parseInt(raw.strip());
            return hours >= 1 && hours <= 720 ? hours : DEFAULT_PROJECT_NUDGE_HOURS;
        } catch (NumberFormatException e) {
            return DEFAULT_PROJECT_NUDGE_HOURS;
        }
    }

    /** The saved notification-retention; 0 keeps notifications forever (default 90 days). */
    public static int notificationRetentionDays(Map<String, String> all, int fallback) {
        String raw = all == null ? null : all.get(NOTIFICATION_RETENTION_DAYS);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int days = Integer.parseInt(raw.strip());
            return days >= 0 && days <= 3650 ? days : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** What an administrator typed; throws for anything outside 1–3650. */    public static int checkRetentionDays(Integer days) {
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
