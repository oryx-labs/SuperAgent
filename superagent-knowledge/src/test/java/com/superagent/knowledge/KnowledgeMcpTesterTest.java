package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.knowledge.KnowledgeAdapter;
import com.superagent.core.knowledge.KnowledgeAuthMode;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseKind;
import com.superagent.core.security.SecretCipher;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class KnowledgeMcpTesterTest {

    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");

    private final KnowledgeSearchServiceTest.Bases store = new KnowledgeSearchServiceTest.Bases();
    private final KnowledgeAdapters adapters = new KnowledgeAdapters(List.of(
            new FakeAdapter("feishu_docs", KnowledgeAdapter.Access.CONNECTOR, Set.of("ada"))));
    private final KnowledgeCredentialService credentials =
            new KnowledgeCredentialService(store, mock(SecretCipher.class),
                    new KnowledgeOAuthService(store, mock(SecretCipher.class)), adapters);
    private final KnowledgeMcpTester tester = new KnowledgeMcpTester(store, new McpKnowledgeClient(credentials),
            adapters, credentials);

    @Test
    void builtInIsHealthyWithoutACall() {
        KnowledgeBase base = tester.test(KnowledgeBase.builtin(NOW), "ada");
        assertThat(base.health()).isEqualTo("ok");
        assertThat(base.lastError()).isNull();
    }

    @Test
    void anAdapterIsTestedWithOneSearchAsWhoeverTests() {
        KnowledgeBase feishu = new KnowledgeBase("a1", "飞书", KnowledgeBaseKind.ADAPTER, null,
                "{\"adapter\":\"feishu_docs\"}", true, KnowledgeAuthMode.CONNECTOR, "unknown", null, null, NOW, NOW);
        assertThat(tester.test(feishu, "ada").health()).isEqualTo("ok");
        assertThat(tester.test(feishu, "bob").health()).isEqualTo("auth"); // bob hasn't authorised the connector

        KnowledgeBase gone = new KnowledgeBase("a2", "旧的", KnowledgeBaseKind.ADAPTER, null,
                "{\"adapter\":\"removed\"}", true, KnowledgeAuthMode.NONE, "unknown", null, null, NOW, NOW);
        KnowledgeBase tested = tester.test(gone, "ada");
        assertThat(tested.health()).isEqualTo("error");
        assertThat(tested.lastError()).contains("没有安装");
    }

    @Test
    void picksAConfiguredToolOrAnySearchTool() throws Exception {
        List<JsonNode> tools = tools("[{\"name\":\"lookup\"},{\"name\":\"knowledge_search\"}]");
        assertThat(McpKnowledgeClient.pickTool(tools, "lookup")).isEqualTo("lookup");
        assertThat(McpKnowledgeClient.pickTool(tools, "missing")).isNull();
        assertThat(McpKnowledgeClient.pickTool(tools, "")).isEqualTo("knowledge_search");

        List<JsonNode> onlyLookup = tools("[{\"name\":\"lookup\"}]");
        assertThat(McpKnowledgeClient.pickTool(onlyLookup, "")).isNull();

        List<JsonNode> searchDocs = tools("[{\"name\":\"search_docs\"}]");
        assertThat(McpKnowledgeClient.pickTool(searchDocs, "")).isEqualTo("search_docs");
    }

    private static List<JsonNode> tools(String json) throws Exception {
        JsonNode array = new ObjectMapper().readTree(json);
        List<JsonNode> out = new ArrayList<>();
        array.forEach(out::add);
        return out;
    }
}
