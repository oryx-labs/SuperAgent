package com.superagent.knowledge;

import com.superagent.api.knowledge.DocSyncDto;
import com.superagent.core.knowledge.DocSpaceSource;
import com.superagent.core.knowledge.KnowledgeIndex;
import com.superagent.core.tenant.CompanyStore;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** External document sync: incremental by marker, backoff on failure, only the selected spaces, removed docs leave. */
class ExternalDocSyncTest {

    private static final Instant NOW = Instant.parse("2026-12-17T08:00:00Z");

    private static class Index implements KnowledgeIndex {
        final Map<String, String> texts = new LinkedHashMap<>();
        final List<String> removed = new ArrayList<>();

        @Override
        public void changed(String sourceType, String sourceId, String title, String text, String owner,
                            String agentId, String projectId, Instant sourceUpdatedAt) {
            texts.put(sourceType + "|" + sourceId, title + "|" + text);
        }

        @Override
        public void removed(String sourceType, String sourceId) {
            texts.remove(sourceType + "|" + sourceId);
            removed.add(sourceType + "|" + sourceId);
        }
    }

    private static class Docs implements DocSpaceSource {
        final Map<String, List<DocEntry>> spaces = new LinkedHashMap<>();
        final Map<String, String> texts = new LinkedHashMap<>();
        final List<String> listed = new ArrayList<>();
        final List<String> read = new ArrayList<>();
        RuntimeException failure;

        @Override
        public String id() {
            return "feishu";
        }

        @Override
        public String label() {
            return "飞书";
        }

        @Override
        public List<Space> spaces(String owner) {
            return spaces.keySet().stream().map(k -> new Space(k, k)).toList();
        }

        @Override
        public List<DocEntry> list(String owner, String space) {
            listed.add(space);
            if (failure != null) {
                throw failure;
            }
            return spaces.getOrDefault(space, List.of());
        }

        @Override
        public String read(String owner, String space, DocEntry doc) {
            read.add(doc.id());
            return texts.getOrDefault(doc.id(), "");
        }
    }

    private final Docs docs = new Docs();
    private final Index index = new Index();
    private final com.superagent.core.settings.SystemSettingStore settings = Embeddings.settings();
    private final ExternalDocSync sync = new ExternalDocSync(settings, index, mock(CompanyStore.class), List.of(docs));

    private DocSyncDto saveSelected(String space, String name) {
        return sync.save(List.of(new DocSyncDto.TargetInput("feishu", space, name)), "admin");
    }

    /** Moves the stored backoff deadline into the past, as time passing would. */
    private void clearBackoff() {
        try {
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            var root = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(
                    settings.all().get(ExternalDocSync.STATE));
            var st = (com.fasterxml.jackson.databind.node.ObjectNode) root.get("feishu|f1");
            st.put("nextAt", 0);
            settings.put(ExternalDocSync.STATE, mapper.writeValueAsString(root));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void syncedOnceThenOnlyChangedDocsAreReadAgainAndDeletedOnesLeave() {
        docs.spaces.put("f1", List.of(new DocSpaceSource.DocEntry("d1", "部署手册", "v1", NOW),
                new DocSpaceSource.DocEntry("d2", "备份说明", "v1", NOW)));
        docs.texts.put("d1", "部署步骤");
        docs.texts.put("d2", "备份做法");
        saveSelected("f1", "产品文档");

        sync.onePass();

        assertThat(index.texts).containsEntry("document|feishu:d1", "部署手册|部署步骤")
                .containsEntry("document|feishu:d2", "备份说明|备份做法");
        assertThat(docs.read).containsExactly("d1", "d2");

        docs.read.clear();
        sync.onePass();
        assertThat(docs.read).as("unchanged markers: not read again").isEmpty();
        assertThat(docs.listed).containsExactly("f1", "f1");

        docs.spaces.put("f1", List.of(new DocSpaceSource.DocEntry("d1", "部署手册", "v2", NOW)));
        docs.texts.put("d1", "部署步骤（新版）");
        sync.onePass();
        assertThat(docs.read).containsExactly("d1");
        assertThat(index.texts).containsEntry("document|feishu:d1", "部署手册|部署步骤（新版）")
                .doesNotContainKey("document|feishu:d2");
        assertThat(index.removed).containsExactly("document|feishu:d2");
    }

    @Test
    void aFailingSpaceBacksOffAndTheNextSuccessResetsIt() {
        docs.spaces.put("f1", List.of(new DocSpaceSource.DocEntry("d1", "部署手册", "v1", NOW)));
        docs.texts.put("d1", "部署步骤");
        saveSelected("f1", "产品文档");
        docs.failure = new IllegalStateException("飞书拒绝了请求");

        sync.onePass();

        DocSyncDto.TargetView failed = sync.current().targets().get(0);
        assertThat(failed.failures()).isEqualTo(1);
        assertThat(failed.lastError()).contains("飞书拒绝了请求");
        assertThat(failed.nextAt()).isNotNull().isGreaterThan(System.currentTimeMillis());

        docs.listed.clear();
        sync.onePass();
        assertThat(docs.listed).as("backing off: not asked this time").isEmpty();

        docs.failure = null;
        clearBackoff();
        sync.onePass();
        DocSyncDto.TargetView ok = sync.current().targets().get(0);
        assertThat(ok.failures()).isZero();
        assertThat(ok.lastError()).isNull();
        assertThat(ok.docs()).isEqualTo(1);
        assertThat(index.texts).containsKey("document|feishu:d1");
    }

    @Test
    void droppingASpaceRemovesItsSyncedDocuments() {
        docs.spaces.put("f1", List.of(new DocSpaceSource.DocEntry("d1", "部署手册", "v1", NOW)));
        docs.texts.put("d1", "部署步骤");
        saveSelected("f1", "产品文档");
        sync.onePass();
        assertThat(index.texts).hasSize(1);

        sync.save(List.of(), "admin");

        assertThat(index.texts).isEmpty();
        assertThat(sync.current().targets()).isEmpty();
    }
}
