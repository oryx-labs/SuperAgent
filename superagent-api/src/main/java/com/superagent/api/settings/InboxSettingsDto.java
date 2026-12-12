package com.superagent.api.settings;

import java.util.List;

/**
 * The company's inbox settings: how long a conversation must stay quiet before its messages are handled, when
 * the daily digest goes out, which deterministic signals raise a message's floor, what is filtered out, and whether
 * a message that asks for work becomes a task proposal.
 * Null on a save keeps the saved value; blank digest time restores the default.
 */
public record InboxSettingsDto(Integer quietMinutes, String digestTime, Boolean upgradeNotify, Boolean upgradeTodo,
                               List<String> blockedKeywords, List<String> blockedSources,
                               Boolean autoTask, List<String> autoTaskKeywords, Integer autoTaskMax) {
}
