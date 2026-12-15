package com.superagent.docs;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FeishuDocsKnowledgeAdapterTest {

    @Test
    void theSnippetIsTheTextAroundTheQuery() {
        String text = "开头。".repeat(200) + "部署步骤：先停服务，再备份。" + "结尾。".repeat(200);
        String snippet = FeishuDocsKnowledgeAdapter.snippet(text, "部署步骤");
        assertThat(snippet).startsWith("…").endsWith("…").contains("部署步骤：先停服务");
        assertThat(FeishuDocsKnowledgeAdapter.snippet("短文\n  两行", "没有的词")).isEqualTo("短文 两行");
        assertThat(FeishuDocsKnowledgeAdapter.snippet(null, "x")).isEmpty();
    }
}
