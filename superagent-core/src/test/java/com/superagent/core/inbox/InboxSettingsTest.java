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
}
