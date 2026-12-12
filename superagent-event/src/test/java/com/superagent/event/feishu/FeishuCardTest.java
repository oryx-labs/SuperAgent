package com.superagent.event.feishu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Feishu cards: the first line is the header, the body renders as lark_md. */
class FeishuCardTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void aCardCarriesAHeaderAndTheMarkdownBody() throws Exception {
        JsonNode card = JSON.readTree(FeishuConnector.card("周报\n本周完成 3 项", true));

        assertThat(card.path("header").path("title").path("content").asText()).isEqualTo("周报");
        assertThat(card.path("elements").get(0).path("text").path("tag").asText()).isEqualTo("lark_md");
        assertThat(card.path("elements").get(0).path("text").path("content").asText())
                .contains("本周完成 3 项");
    }

    @Test
    void markdownNeedsNoHeader() throws Exception {
        JsonNode card = JSON.readTree(FeishuConnector.card("**hi**", false));

        assertThat(card.has("header")).isFalse();
        assertThat(card.path("elements").get(0).path("text").path("content").asText()).isEqualTo("**hi**");
    }
}
