package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.provider.ModelRouter;
import com.superagent.core.usage.UsageContext;
import com.superagent.platform.provider.ModelCall;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Rerank: the model's order wins, unknown numbers are ignored, and any failure keeps the merged order. */
class KnowledgeRerankerTest {

    private static KnowledgeHit hit(String ref, String title) {
        return new KnowledgeHit("builtin", "内置", "file", ref, title, null, "内容 " + ref, null, Instant.EPOCH, 0.01,
                "src-" + ref, List.of());
    }

    private static KnowledgeReranker reranker(ModelCall call) {
        ModelRouter models = mock(ModelRouter.class);
        when(models.recommendedModel("standard")).thenReturn(Optional.of("rerank-model"));
        KnowledgeReranker r = new KnowledgeReranker(call);
        r.setModels(models);
        return r;
    }

    @Test
    void theModelsOrderWinsAndUnmentionedCandidatesFollowInTheirOldOrder() {
        ModelCall call = mock(ModelCall.class);
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("结果如下：[2, 1]");

        List<KnowledgeHit> out = reranker(call).rerank("部署",
                List.of(hit("a", "手册"), hit("b", "部署步骤"), hit("c", "其他")));

        assertThat(out).extracting(KnowledgeHit::ref).containsExactly("b", "a", "c");
        verify(call).ask(eq("rerank-model"), contains("用户问题：部署"), anyLong(), any(UsageContext.class));
    }

    @Test
    void badNumbersAreDroppedAndAFailureKeepsTheMergedOrder() {
        ModelCall call = mock(ModelCall.class);
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("[9, 2, 0]");
        List<KnowledgeHit> original = List.of(hit("a", "A"), hit("b", "B"));
        assertThat(reranker(call).rerank("部署", original)).extracting(KnowledgeHit::ref).containsExactly("b", "a");

        ModelCall failing = mock(ModelCall.class);
        when(failing.ask(anyString(), anyString(), anyLong(), any())).thenThrow(new IllegalStateException("down"));
        assertThat(reranker(failing).rerank("部署", original)).isEqualTo(original);

        ModelCall prose = mock(ModelCall.class);
        when(prose.ask(anyString(), anyString(), anyLong(), any())).thenReturn("我觉得第 2 个最好");
        assertThat(reranker(prose).rerank("部署", original)).isEqualTo(original);
    }

    @Test
    void withoutACandidatePairOrAModelNothingIsAsked() {
        ModelCall call = mock(ModelCall.class);
        assertThat(reranker(call).rerank("部署", List.of(hit("a", "A")))).hasSize(1);
        KnowledgeReranker noModel = new KnowledgeReranker(call);
        assertThat(noModel.rerank("部署", List.of(hit("a", "A"), hit("b", "B")))).hasSize(2);
        verifyNoInteractions(call);
    }
}
