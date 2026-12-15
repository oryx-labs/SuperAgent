package com.superagent.api.settings;

import java.util.List;

/**
 * The company's inbox settings: how long a conversation must stay quiet before its messages are handled, when
 * the daily digest goes out, which deterministic signals raise a message's floor, what is filtered out, and whether
 * a message that asks for work becomes a task proposal.
 * Null on a save keeps the saved value; blank digest time restores the default.
 */
public record InboxSettingsDto(Integer quietMinutes, String digestTime, Boolean digestPush, Boolean upgradeNotify,
                               Boolean upgradeTodo, List<String> blockedKeywords, List<String> blockedSources,
                               Boolean autoTask, Boolean autoTaskCreate, List<String> autoTaskKeywords,
                               Integer autoTaskMax, Integer clusterRetentionDays, Integer notificationRetentionDays) {

    /** The pre-retention shape, so older callers and tests keep compiling. */
    public InboxSettingsDto(Integer quietMinutes, String digestTime, Boolean digestPush, Boolean upgradeNotify,
                            Boolean upgradeTodo, List<String> blockedKeywords, List<String> blockedSources,
                            Boolean autoTask, Boolean autoTaskCreate, List<String> autoTaskKeywords,
                            Integer autoTaskMax) {
        this(quietMinutes, digestTime, digestPush, upgradeNotify, upgradeTodo, blockedKeywords, blockedSources,
                autoTask, autoTaskCreate, autoTaskKeywords, autoTaskMax, null, null);
    }

    /** The pre-digest-push shape, so older callers and tests keep compiling. */
    public InboxSettingsDto(Integer quietMinutes, String digestTime, Boolean upgradeNotify, Boolean upgradeTodo,
                            List<String> blockedKeywords, List<String> blockedSources, Boolean autoTask,
                            Boolean autoTaskCreate, List<String> autoTaskKeywords, Integer autoTaskMax) {
        this(quietMinutes, digestTime, null, upgradeNotify, upgradeTodo, blockedKeywords, blockedSources, autoTask,
                autoTaskCreate, autoTaskKeywords, autoTaskMax, null, null);
    }
}
