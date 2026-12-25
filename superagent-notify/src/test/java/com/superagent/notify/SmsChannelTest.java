package com.superagent.notify;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SmsChannelTest {

    @Test
    void applyParamOrderReordersAndAppendsRemainder() {
        Map<String, String> base = Map.of("title", "T", "severity", "high", "body", "B");
        Map<String, String> reordered = SmsChannel.applyParamOrder(base, "body,title");
        // body first, title second, severity appended
        var keys = reordered.keySet().toArray();
        assertThat(keys[0]).isEqualTo("body");
        assertThat(keys[1]).isEqualTo("title");
        assertThat(reordered).containsKey("severity"); // remainder present
    }

    @Test
    void applyParamOrderNullOrBlankReturnsSameMap() {
        Map<String, String> base = Map.of("title", "T", "severity", "high", "body", "B");
        assertThat(SmsChannel.applyParamOrder(base, null)).isSameAs(base);
        assertThat(SmsChannel.applyParamOrder(base, "   ")).isSameAs(base);
        assertThat(SmsChannel.applyParamOrder(base, "")).isSameAs(base);
    }

    @Test
    void applyParamOrderIgnoresUnknownKeysInOrder() {
        Map<String, String> base = Map.of("title", "T", "body", "B");
        Map<String, String> result = SmsChannel.applyParamOrder(base, "nonexistent,title,body");
        var keys = result.keySet().toArray();
        assertThat(keys[0]).isEqualTo("title");
        assertThat(keys[1]).isEqualTo("body");
        assertThat(result).doesNotContainKey("nonexistent");
    }
}
