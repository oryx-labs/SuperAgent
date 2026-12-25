package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeAdapter;
import com.superagent.core.knowledge.KnowledgeAuthMode;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseAuth;
import com.superagent.core.knowledge.KnowledgeBaseKind;
import com.superagent.core.knowledge.KnowledgeBaseStore;
import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import com.superagent.core.knowledge.KnowledgeChunkStore.ChunkVector;
import com.superagent.core.knowledge.KnowledgeChunkStore.VectorHit;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.core.knowledge.KnowledgeSearchResult;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KnowledgeSearchServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");

    static class Bases implements KnowledgeBaseStore {
        final Map<String, KnowledgeBase> rows = new LinkedHashMap<>();
        final Map<String, KnowledgeBaseAuth> auths = new HashMap<>();

        public List<KnowledgeBase> list() {
            return new ArrayList<>(rows.values());
        }

        public Optional<KnowledgeBase> find(String id) {
            return Optional.ofNullable(rows.get(id));
        }

        public KnowledgeBase save(KnowledgeBase base) {
            rows.put(base.id(), base);
            return base;
        }

        public void delete(String id) {
            rows.remove(id);
        }

        public Optional<KnowledgeBaseAuth> auth(String baseId, String owner) {
            return Optional.ofNullable(auths.get(baseId + "|" + owner));
        }

        public List<KnowledgeBaseAuth> auths(String owner) {
            return auths.values().stream().filter(a -> a.owner().equals(owner)).toList();
        }

        public void saveAuth(KnowledgeBaseAuth auth) {
            auths.put(auth.baseId() + "|" + auth.owner(), auth);
        }

        public void deleteAuths(String baseId) {
            auths.values().removeIf(a -> a.baseId().equals(baseId));
        }

        final Map<String, List<String>> selections = new HashMap<>();

        public List<String> selection(String scopeType, String scopeId) {
            return selections.getOrDefault(scopeType + "|" + scopeId, List.of());
        }

        public void saveSelection(String scopeType, String scopeId, List<String> baseIds) {
            if (baseIds == null || baseIds.isEmpty()) {
                selections.remove(scopeType + "|" + scopeId);
            } else {
                selections.put(scopeType + "|" + scopeId, List.copyOf(baseIds));
            }
        }
    }

    static class Chunks implements KnowledgeChunkStore {
        final List<KnowledgeChunk> rows = new ArrayList<>();

        public void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks) {
            deleteSource(baseId, sourceType, sourceId);
            rows.addAll(chunks);
        }

        public void deleteSource(String baseId, String sourceType, String sourceId) {
            rows.removeIf(c -> c.baseId().equals(baseId) && c.sourceType().equals(sourceType)
                    && c.sourceId().equals(sourceId));
        }

        public List<KnowledgeChunk> search(String query, String owner, String agentId, String projectId, int limit) {
            return rows.stream()
                    .filter(c -> c.text().contains(query))
                    .filter(c -> Objects.equals(c.owner(), owner) || Objects.equals(c.agentId(), agentId)
                            || Objects.equals(c.projectId(), projectId))
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<KnowledgeChunk> search(String query, String owner, String agentId, String projectId,
                                           List<String> fileIds, int limit) {
            return rows.stream()
                    .filter(c -> c.text().contains(query))
                    .filter(c -> Objects.equals(c.owner(), owner) || Objects.equals(c.agentId(), agentId)
                            || projectId != null && projectId.equals(c.projectId()) // as in SQL: NULL matches nothing
                            || "file".equals(c.sourceType()) && fileIds.contains(c.sourceId()))
                    .limit(limit)
                    .toList();
        }

        public void saveVectors(List<ChunkVector> vectors) {
        }

        public List<VectorHit> searchVector(float[] query, String model, int dim, String owner, String agentId,
                                            String projectId, int limit) {
            return List.of();
        }

        public List<KnowledgeChunk> missingVectors(String model, int limit) {
            return List.of();
        }
    }

    private final McpKnowledgeClient mcp = mock(McpKnowledgeClient.class);
    private final KnowledgeCredentialService credentials = mock(KnowledgeCredentialService.class);
    private final FakeAdapter rag = new FakeAdapter("lightrag", KnowledgeAdapter.Access.BASE, java.util.Set.of());

    private KnowledgeSearchService service(Bases bases, Chunks chunks) {
        return service(bases, chunks, true);
    }

    private KnowledgeSearchService service(Bases bases, Chunks chunks, boolean authorised) {
        when(credentials.canSearch(any(), any())).thenReturn(authorised);
        BuiltinKnowledgeSearcher builtin = new BuiltinKnowledgeSearcher(chunks, Embeddings.none());
        builtin.setFileAccess(new com.superagent.core.file.FileAccess() {
            @Override public boolean canRead(String fileId, String user) { return true; }
            @Override public boolean canManage(String fileId, String user) { return false; }
        });
        return new KnowledgeSearchService(bases, builtin, mcp, credentials,
                new KnowledgeAdapters(List.of(rag)));
    }

    private static KnowledgeChunk fileChunk() {
        return new KnowledgeChunk("c1", KnowledgeBase.BUILTIN_ID, "file", "f1", 0, "部署手册",
                "第 3 页", "部署步骤：先停服务，再备份。", "ada", null, null, NOW);
    }

    private static KnowledgeBase external(String id, String name, KnowledgeBaseKind kind, boolean enabled) {
        return new KnowledgeBase(id, name, kind, "https://example.test/mcp", null, enabled,
                KnowledgeAuthMode.OAUTH, "unknown", null, null, NOW, NOW);
    }

    @Test
    void rerankReordersTheMergedHitsOnlyWhenTheCompanyTurnsItOn() {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        Chunks chunks = new Chunks();
        chunks.rows.add(new KnowledgeChunk("c1", KnowledgeBase.BUILTIN_ID, "file", "f1", 0, "部署手册一", null,
                "部署步骤一", "ada", null, null, NOW));
        chunks.rows.add(new KnowledgeChunk("c2", KnowledgeBase.BUILTIN_ID, "file", "f2", 0, "部署手册二", null,
                "部署步骤二", "ada", null, null, NOW.plusSeconds(1)));
        KnowledgeReranker reranker = mock(KnowledgeReranker.class);
        when(reranker.rerank(anyString(), any())).thenAnswer(i -> {
            List<KnowledgeHit> in = new ArrayList<>(i.getArgument(1));
            java.util.Collections.reverse(in);
            return in;
        });
        KnowledgeSearchQuery query = new KnowledgeSearchQuery("部署", List.of(), List.of(), "ada", null, null, 8);

        KnowledgeSearchService off = service(bases, chunks);
        off.setReranker(reranker);
        off.search(query);
        verify(reranker, never()).rerank(anyString(), any());

        KnowledgeSearchSettings settings = new KnowledgeSearchSettings(Embeddings.settings());
        settings.save(new KnowledgeSearchSettings.Settings("off", 8, 300, 10, true));
        KnowledgeSearchService on = service(bases, chunks);
        on.setSearchSettings(settings);
        on.setReranker(reranker);
        KnowledgeSearchResult result = on.search(query);

        assertThat(result.hits()).extracting(KnowledgeHit::sourceId).containsExactly("f2", "f1");
    }

    @Test
    void queriesEveryEnabledBaseAndMergesTheirHits() throws Exception {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        bases.save(external("kb-mcp", "飞书", KnowledgeBaseKind.MCP, true));
        bases.save(external("kb-off", "关掉的", KnowledgeBaseKind.ADAPTER, false));
        Chunks chunks = new Chunks();
        chunks.rows.add(fileChunk());
        when(mcp.search(any(), any())).thenReturn(List.of(new KnowledgeHit("kb-mcp", "飞书", "document", "d1",
                "飞书文档", null, "相关片段", "https://example.test/d1", NOW, 0.9)));

        KnowledgeSearchResult result = service(bases, chunks).search(new KnowledgeSearchQuery("部署", List.of(),
                List.of(), "ada", null, null, 8));

        assertThat(result.hits()).hasSize(2);
        assertThat(result.hits()).extracting(KnowledgeHit::base)
                .containsExactlyInAnyOrder("builtin", "kb-mcp");
        assertThat(result.bases()).containsExactly("builtin", "kb-mcp");
        assertThat(result.unavailable()).isEmpty();
    }

    @Test
    void aNamedSubsetIsTheOnlyThingQueried() throws Exception {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        bases.save(external("kb-mcp", "飞书", KnowledgeBaseKind.MCP, true));
        when(mcp.search(any(), any())).thenReturn(List.of());

        KnowledgeSearchResult result = service(bases, new Chunks()).search(new KnowledgeSearchQuery("x",
                List.of("kb-mcp"), List.of(), "ada", null, null, 8));

        assertThat(result.bases()).containsExactly("kb-mcp");
        assertThat(result.hits()).isEmpty();
        assertThat(result.unavailable()).isEmpty();
    }

    @Test
    void anAgentsNarrowingIsWhatItSearchesAndCannotBeWidened() throws Exception {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        bases.save(external("kb-mcp", "飞书", KnowledgeBaseKind.MCP, true));
        bases.saveSelection("agent", "a1", List.of("kb-mcp"));
        when(mcp.search(any(), any())).thenReturn(List.of());
        KnowledgeSearchService service = service(bases, new Chunks());

        KnowledgeSearchResult narrowed = service.search(new KnowledgeSearchQuery("x", List.of(), List.of(), "ada",
                "a1", null, 8));
        assertThat(narrowed.bases()).containsExactly("kb-mcp");

        KnowledgeSearchResult widened = service.search(new KnowledgeSearchQuery("x", List.of("builtin"), List.of(),
                "ada", "a1", null, 8));
        assertThat(widened.bases()).isEmpty();
        assertThat(widened.unavailable()).singleElement()
                .satisfies(u -> assertThat(u.reason()).isEqualTo("not_selected"));

        KnowledgeSearchResult otherAgent = service.search(new KnowledgeSearchQuery("x", List.of(), List.of(), "ada",
                "a2", null, 8));
        assertThat(otherAgent.bases()).containsExactly("builtin", "kb-mcp");
    }

    @Test
    void aSearchWithAProjectsAgentFindsTheProjectsFilesAndMemoryForAMemberOnly() {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        Chunks chunks = new Chunks();
        chunks.rows.add(fileChunk()); // ada's file, mounted in the project
        chunks.rows.add(new KnowledgeChunk("c2", KnowledgeBase.BUILTIN_ID, KnowledgeSearchQuery.MEMORY_FACT, "m1", 0,
                "项目记忆", null, "部署窗口在周五", null, null, "p1", NOW));
        var projects = mock(com.superagent.core.project.ProjectAccess.class);
        when(projects.projectOfAgent("lead")).thenReturn(java.util.Optional.of("p1"));
        when(projects.member("p1", "bob")).thenReturn(true);
        when(projects.itemsInProject("p1", com.superagent.core.project.ProjectItemKind.FILE, "bob"))
                .thenReturn(List.of("f1"));
        when(credentials.canSearch(any(), any())).thenReturn(true);
        BuiltinKnowledgeSearcher builtin = new BuiltinKnowledgeSearcher(chunks, Embeddings.none());
        builtin.setFileAccess(new com.superagent.core.file.FileAccess() {
            @Override public boolean canRead(String fileId, String user) { return true; }
            @Override public boolean canManage(String fileId, String user) { return false; }
        });
        builtin.setProjects(projects);
        KnowledgeSearchService service = new KnowledgeSearchService(bases, builtin, mcp, credentials,
                new KnowledgeAdapters(List.of(rag)));
        service.setProjects(projects);

        assertThat(service.search(new KnowledgeSearchQuery("部署", List.of(), List.of(), "bob", "lead", null, 8)).hits())
                .extracting(KnowledgeHit::ref).hasSize(2);
        // Someone outside the project, running the same agent's search, finds neither.
        assertThat(service.search(new KnowledgeSearchQuery("部署", List.of(), List.of(), "eve", "lead", null, 8)).hits())
                .isEmpty();
    }

    @Test
    void ownMemoryIsOnlyThisAgentsFactsWhateverItsNarrowing() throws Exception {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        bases.save(external("kb-mcp", "飞书", KnowledgeBaseKind.MCP, true));
        bases.saveSelection("agent", "a1", List.of("kb-mcp")); // narrowed away from the built-in base
        Chunks chunks = new Chunks();
        chunks.rows.add(fileChunk());
        chunks.rows.add(new KnowledgeChunk("m1", KnowledgeBase.BUILTIN_ID, "memory_fact", "a1", 0, "Ada 的记忆",
                "工作约定", "部署前先备份", "ada", "a1", null, NOW));
        chunks.rows.add(new KnowledgeChunk("m2", KnowledgeBase.BUILTIN_ID, "memory_fact", "a2", 0, "Bo 的记忆",
                "工作约定", "部署走蓝绿", "ada", "a2", null, NOW));

        KnowledgeSearchResult result = service(bases, chunks)
                .search(KnowledgeSearchQuery.ownMemory("部署", "ada", "a1", 8));

        assertThat(result.bases()).containsExactly("builtin");
        assertThat(result.hits()).singleElement().satisfies(h -> {
            assertThat(h.type()).isEqualTo("memory_fact");
            assertThat(h.locator()).isEqualTo("工作约定");
            assertThat(h.snippet()).contains("先备份");
        });
        verify(mcp, never()).search(any(), any());
    }

    @Test
    void anAdapterBaseIsQueriedWithThePersonsOwnCredential() throws Exception {
        Bases bases = new Bases();
        bases.save(new KnowledgeBase("kb-rag", "RAG", KnowledgeBaseKind.ADAPTER, "https://example.test",
                "{\"adapter\":\"lightrag\"}", true, KnowledgeAuthMode.PER_USER_KEY, "ok", null, null, NOW, NOW));
        bases.save(new KnowledgeBase("kb-old", "旧的", KnowledgeBaseKind.ADAPTER, null,
                "{\"adapter\":\"removed\"}", true, KnowledgeAuthMode.NONE, "ok", null, null, NOW, NOW));
        KnowledgeSearchService service = service(bases, new Chunks());
        when(credentials.credential(any(), any())).thenReturn(java.util.Optional.of("ada-key"));

        KnowledgeSearchResult result = service.search(new KnowledgeSearchQuery("x", List.of("kb-rag", "kb-old"),
                List.of(), "ada", null, null, 8));

        assertThat(result.bases()).containsExactly("kb-rag");
        assertThat(result.hits()).singleElement().satisfies(h -> assertThat(h.base()).isEqualTo("kb-rag"));
        assertThat(rag.credentials).containsExactly("ada-key");
        assertThat(result.unavailable()).singleElement()
                .satisfies(u -> assertThat(u.reason()).isEqualTo("adapter_missing"));
    }

    @Test
    void typesFilterWhatTheBuiltInBaseReturns() throws Exception {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        Chunks chunks = new Chunks();
        chunks.rows.add(fileChunk());
        when(mcp.search(any(), any())).thenReturn(List.of());

        KnowledgeSearchResult onlyFacts = service(bases, chunks).search(new KnowledgeSearchQuery("部署", List.of(),
                List.of("memory_fact"), "ada", null, null, 8));
        assertThat(onlyFacts.hits()).isEmpty();

        KnowledgeSearchResult onlyFiles = service(bases, chunks).search(new KnowledgeSearchQuery("部署", List.of(),
                List.of("file"), "ada", null, null, 8));
        assertThat(onlyFiles.hits()).hasSize(1);
    }

    @Test
    void anUnauthorisedBaseIsReportedAsNeedsAuth() throws Exception {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        bases.save(external("kb-mcp", "飞书", KnowledgeBaseKind.MCP, true));
        when(mcp.search(any(), any())).thenThrow(new McpAuthRequiredException("需要授权"));

        KnowledgeSearchResult result = service(bases, new Chunks()).search(new KnowledgeSearchQuery("x", List.of(),
                List.of(), "ada", null, null, 8));

        assertThat(result.unavailable()).singleElement()
                .satisfies(u -> assertThat(u.reason()).isEqualTo("needs_auth"));
    }

    @Test
    void aBaseThisPersonHasNotAuthorisedIsNeverQueried() throws Exception {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        bases.save(external("kb-mcp", "飞书", KnowledgeBaseKind.MCP, true));

        KnowledgeSearchResult result = service(bases, new Chunks(), false)
                .search(new KnowledgeSearchQuery("x", List.of(), List.of(), "ada", null, null, 8));

        assertThat(result.unavailable()).singleElement()
                .satisfies(u -> assertThat(u.reason()).isEqualTo("needs_auth"));
        verify(mcp, never()).search(any(), any());
    }

    @Test
    void aFailingBaseIsReportedAsError() throws Exception {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        bases.save(external("kb-mcp", "飞书", KnowledgeBaseKind.MCP, true));
        when(mcp.search(any(), any())).thenThrow(new IOException("boom"));

        KnowledgeSearchResult result = service(bases, new Chunks()).search(new KnowledgeSearchQuery("x", List.of(),
                List.of(), "ada", null, null, 8));

        assertThat(result.unavailable()).singleElement()
                .satisfies(u -> assertThat(u.reason()).isEqualTo("error"));
    }

    @Test
    void hitsOfOneSourceFoldIntoOneWithItsFileIdAndOneMoreSnippet() throws Exception {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        Chunks chunks = new Chunks();
        chunks.rows.add(new KnowledgeChunk("c1", KnowledgeBase.BUILTIN_ID, "file", "f1", 0, "部署手册", "第 1 页",
                "部署步骤：先停服务。", "ada", null, null, NOW));
        chunks.rows.add(new KnowledgeChunk("c2", KnowledgeBase.BUILTIN_ID, "file", "f1", 1, "部署手册", "第 2 页",
                "部署步骤：再备份。", "ada", null, null, NOW));
        chunks.rows.add(new KnowledgeChunk("c3", KnowledgeBase.BUILTIN_ID, "file", "f1", 2, "部署手册", "第 3 页",
                "部署步骤：再检查。", "ada", null, null, NOW));
        chunks.rows.add(new KnowledgeChunk("c4", KnowledgeBase.BUILTIN_ID, "file", "f2", 0, "回滚手册", "第 1 页",
                "部署回滚步骤", "ada", null, null, NOW));
        when(mcp.search(any(), any())).thenReturn(List.of());

        KnowledgeSearchResult result = service(bases, chunks).search(new KnowledgeSearchQuery("部署", List.of(),
                List.of(), "ada", null, null, 8));

        assertThat(result.hits()).hasSize(2); // f1's three chunks fold into one hit; f2 is another source
        assertThat(result.hits()).extracting(KnowledgeHit::sourceId).containsExactlyInAnyOrder("f1", "f2");
        KnowledgeHit f1 = result.hits().stream().filter(h -> "f1".equals(h.sourceId())).findFirst().orElseThrow();
        assertThat(f1.more()).singleElement().satisfies(m -> {
            assertThat(m.snippet()).contains("部署步骤");
            assertThat(m.locator()).isNotBlank();
        });
        assertThat(service(bases, chunks).search(new KnowledgeSearchQuery("部署", List.of(), List.of(), "ada",
                null, null, 1)).hits()).as("the limit counts sources, not slices").hasSize(1);
    }

    @Test
    void hitsAndSnippetsAreCappedByTheSearchSettings() throws Exception {
        Bases bases = new Bases();
        bases.save(KnowledgeBase.builtin(NOW));
        Chunks chunks = new Chunks();
        String longText = "部署".repeat(100);
        for (int i = 0; i < 5; i++) {
            chunks.rows.add(new KnowledgeChunk("c" + i, KnowledgeBase.BUILTIN_ID, "file", "f" + i, 0, "部署手册",
                    "第 " + i + " 页", longText, "ada", null, null, NOW));
        }
        KnowledgeSearchSettings settings = new KnowledgeSearchSettings(Embeddings.settings());
        settings.save(new KnowledgeSearchSettings.Settings("off", 2, 80, 10));
        KnowledgeSearchService service = service(bases, chunks);
        service.setSearchSettings(settings);

        KnowledgeSearchResult result = service.search(new KnowledgeSearchQuery("部署", List.of(), List.of(), "ada",
                null, null, 10));

        assertThat(result.hits()).hasSize(2);
        assertThat(result.hits()).allSatisfy(h -> {
            assertThat(h.snippet()).hasSizeLessThanOrEqualTo(80);
            assertThat(h.snippet()).endsWith("…");
        });
    }
}
