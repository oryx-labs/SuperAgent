package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeAuthMode;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseKind;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LightRagAdapterTest {

    private static final KnowledgeBase BASE = new KnowledgeBase("kb-rag", "RAG", KnowledgeBaseKind.ADAPTER,
            "https://rag.example.com", null, true, KnowledgeAuthMode.NONE, "ok", null, null, Instant.EPOCH, Instant.EPOCH);

    @Test
    void theRetrievedContextIsOneHitAndNothingFoundIsNoHit() throws Exception {
        assertThat(LightRagAdapter.hits(BASE, "部署", "{\"response\":\"-----Entities-----\\n部署流程 …\"}"))
                .singleElement().satisfies(h -> {
                    assertThat(h.base()).isEqualTo("kb-rag");
                    assertThat(h.type()).isEqualTo("rag_context");
                    assertThat(h.snippet()).startsWith("-----Entities-----");
                });
        assertThat(LightRagAdapter.hits(BASE, "x", "{\"response\":\"\"}")).isEmpty();
        assertThat(LightRagAdapter.hits(BASE, "x", "{\"response\":\"Sorry, I'm not able to provide an answer.\"}"))
                .isEmpty();
        assertThatThrownBy(() -> LightRagAdapter.hits(BASE, "x", "<html>")).hasMessageContaining("JSON");
    }
}
