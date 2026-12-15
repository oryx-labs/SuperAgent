package com.superagent.core.inbox;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Company policy filters: a blocked source or a blocked word stops a message before triage. */
class InboxSettingsTest {

    @Test
    void aBlockedSourceIsFiltered() {
        Map<String, String> all = Map.of(InboxSettings.BLOCKED_SOURCES, "dingtalk, wecom");

        assertThat(InboxSettings.blockedReason(all, "dingtalk", "hi")).contains("dingtalk");
        assertThat(InboxSettings.blockedReason(all, "feishu", "hi")).isNull();
    }

    @Test
    void aBlockedKeywordIsMatchedCaseInsensitively() {
        Map<String, String> all = Map.of(InboxSettings.BLOCKED_KEYWORDS, "广告, spam");

        assertThat(InboxSettings.blockedReason(all, "feishu", "这里有 SPAM 内容")).contains("spam");
        assertThat(InboxSettings.blockedReason(all, "feishu", "正常消息")).isNull();
    }

    @Test
    void noPolicyMeansNothingIsBlocked() {
        assertThat(InboxSettings.blockedReason(Map.of(), "feishu", "hi")).isNull();
        assertThat(InboxSettings.blockedReason(null, "feishu", "hi")).isNull();
    }

    @Test
    void anOvernightDoNotDisturbWindowDefersToItsEnd() {
        Map<String, String> all = Map.of(InboxSettings.DND_START, "22:00", InboxSettings.DND_END, "08:00");
        java.time.ZoneId zone = java.time.ZoneId.of("Asia/Shanghai");
        java.time.Instant night = java.time.ZonedDateTime.of(2026, 11, 5, 23, 0, 0, 0, zone).toInstant();

        assertThat(InboxSettings.inDnd(all, night.atZone(zone))).isTrue();
        assertThat(InboxSettings.nextAllowed(all, night, zone))
                .isEqualTo(java.time.ZonedDateTime.of(2026, 11, 6, 8, 0, 0, 0, zone).toInstant());

        java.time.Instant noon = java.time.ZonedDateTime.of(2026, 11, 5, 12, 0, 0, 0, zone).toInstant();
        assertThat(InboxSettings.inDnd(all, noon.atZone(zone))).isFalse();
        assertThat(InboxSettings.nextAllowed(all, noon, zone)).isEqualTo(noon);
    }

    @Test
    void configuredRulesAreParsedWithDefaults() {
        assertThat(InboxSettings.urgentWords(Map.of())).contains("紧急");
        assertThat(InboxSettings.urgentWords(Map.of(InboxSettings.URGENT_WORDS, "生产事故")))
                .containsExactly("生产事故");
        assertThat(InboxSettings.importantPeople(Map.of(InboxSettings.IMPORTANT_PEOPLE, "Alice, Bob")))
                .containsExactly("alice", "bob");
        assertThat(InboxSettings.actionThreshold(Map.of(InboxSettings.ACTION_THRESHOLD, "0.7"))).isEqualTo(0.7);
        assertThat(InboxSettings.notifyPerHour(Map.of(InboxSettings.NOTIFY_PER_HOUR, "3"))).isEqualTo(3);
        assertThat(InboxSettings.autoTaskRisk(Map.of())).contains("发送");
        assertThat(InboxSettings.autoTaskSources(Map.of(InboxSettings.AUTO_TASK_SOURCES, "Feishu")))
                .containsExactly("feishu");
    }
}
