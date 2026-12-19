package com.superagent.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearch;
import com.superagent.core.knowledge.KnowledgeSearchResult;
import com.superagent.core.task.TaskAgentStore;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.runtime.mcp.McpToolException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** One agent round may search only so many times; the next round starts a fresh count. */
class KnowledgeMcpToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static McpGrants.Grant grant(String token) {
        return new McpGrants.Grant(token, McpGrants.Kind.CHAT, "ada", null, null, null, null, null);
    }

    @Test
    void searchesPerRoundAreCappedAndTheNextRoundStartsFresh() throws Exception {
        KnowledgeSearch search = q -> new KnowledgeSearchResult(List.of(), List.of(), List.of());
        KnowledgeMcpTools tools = new KnowledgeMcpTools(search, mock(TaskAgentStore.class));
        KnowledgeSearchSettings settings = new KnowledgeSearchSettings(Embeddings.settings());
        settings.save(new KnowledgeSearchSettings.Settings("off", 8, 300, 2));
        tools.setSearchSettings(settings);
        var args = JSON.readTree("{\"query\":\"部署\"}");

        tools.call(grant("round-1"), "knowledge_search", args);
        tools.call(grant("round-1"), "knowledge_search", args);
        assertThatThrownBy(() -> tools.call(grant("round-1"), "knowledge_search", args))
                .isInstanceOf(McpToolException.class).hasMessageContaining("上限");

        assertThat(tools.call(grant("round-2"), "knowledge_search", args).text()).isNotBlank();
    }

    @Test
    void aFoldedFileHitListsItsOtherSnippetAndPointsAtTheFileTools() throws Exception {
        KnowledgeHit hit = new KnowledgeHit("builtin", "内置", "file", "file:f1#0", "部署手册", "第 1 页", "先停服务",
                null, Instant.now(), 1.0, "f1", List.of(new KnowledgeHit.Segment("file:f1#1", "第 2 页", "再备份")));
        KnowledgeSearch search = q -> new KnowledgeSearchResult(List.of(hit), List.of("builtin"), List.of());
        KnowledgeMcpTools tools = new KnowledgeMcpTools(search, mock(TaskAgentStore.class));
        var args = JSON.readTree("{\"query\":\"部署\"}");

        String text = tools.call(grant("r1"), "knowledge_search", args).text();

        assertThat(text).contains("部署手册", "先停服务", "再备份", "file_read", "file_pull");
    }
}
