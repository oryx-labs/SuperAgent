package com.superagent.worker.gateway;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VendorUsageParserTest {

    @Test
    void openaiChatCompletions() {
        var s = VendorUsageParser.parse("""
                {"usage":{"prompt_tokens":100,"completion_tokens":40,"prompt_tokens_details":{"cached_tokens":30}}}
                """).orElseThrow();
        assertThat(s.total()).isEqualTo(140);
        // prompt_tokens includes cache: split out so the cache read prices like a cache read
        assertThat(s).extracting(VendorUsageParser.Snippet::input, VendorUsageParser.Snippet::cacheRead,
                VendorUsageParser.Snippet::cacheWrite, VendorUsageParser.Snippet::output).containsExactly(70L, 30L, 0L, 40L);
    }

    @Test
    void anthropicMessages() {
        var s = VendorUsageParser.parse("""
                {"usage":{"input_tokens":70,"cache_read_input_tokens":30,"cache_creation_input_tokens":5,"output_tokens":40}}
                """).orElseThrow();
        assertThat(s.total()).isEqualTo(145);
        assertThat(s).extracting(VendorUsageParser.Snippet::input, VendorUsageParser.Snippet::cacheRead,
                VendorUsageParser.Snippet::cacheWrite, VendorUsageParser.Snippet::output)
                .containsExactly(70L, 30L, 5L, 40L);
    }

    @Test
    void responsesCompletedNestedUsage() {
        var s = VendorUsageParser.parse("""
                {"type":"response.completed","response":{"usage":{"input_tokens":50,"output_tokens":8,"input_tokens_details":{"cached_tokens":20}}}}
                """).orElseThrow();
        assertThat(s.total()).isEqualTo(58);
        assertThat(s).extracting(VendorUsageParser.Snippet::input, VendorUsageParser.Snippet::cacheRead,
                VendorUsageParser.Snippet::output).containsExactly(30L, 20L, 8L);
    }

    @Test
    void ignoresDoneAndEmpty() {
        assertThat(VendorUsageParser.parse("[DONE]")).isEmpty();
        assertThat(VendorUsageParser.parse("{}")).isEmpty();
    }
}
