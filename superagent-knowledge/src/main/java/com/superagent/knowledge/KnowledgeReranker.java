package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.provider.ModelRouter;
import com.superagent.core.usage.UsageContext;
import com.superagent.platform.provider.ModelCall;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Optional second-stage rerank (a company switch): after the built-in hybrid search and the base merge have ordered
 * the best candidates, the company's model is shown the query and those snippets and asked to put them in relevance
 * order. The tokens go on the company (knowledge), like the index embeddings; any failure keeps the merged order.
 */
@Component
public class KnowledgeReranker {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeReranker.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    /** The tier whose recommended model is used, as for the embeddings; the cheapest model when none is recommended. */
    static final String TIER = "standard";
    static final long TIMEOUT_SECONDS = 25;
    static final int MAX_CANDIDATE_CHARS = 400;

    private final ModelCall modelCall;
    private ModelRouter models; // optional: null in tests

    public KnowledgeReranker(ModelCall modelCall) {
        this.modelCall = modelCall;
    }

    @Autowired(required = false)
    void setModels(ModelRouter models) {
        this.models = models;
    }

    /** The candidates reordered by the model, or the same list when there is no model or the call fails. */
    public List<KnowledgeHit> rerank(String query, List<KnowledgeHit> hits) {
        if (query == null || query.isBlank() || hits == null || hits.size() < 2 || modelCall == null) {
            return hits == null ? List.of() : hits;
        }
        String model = model();
        if (model == null) {
            return hits;
        }
        try {
            String answer = modelCall.ask(model, prompt(query, hits), TIMEOUT_SECONDS,
                    new UsageContext(null, UsageContext.SOURCE_KNOWLEDGE, null, null, null, null));
            List<Integer> order = parse(answer, hits.size());
            if (order.isEmpty()) {
                return hits;
            }
            List<KnowledgeHit> out = new ArrayList<>(hits.size());
            Set<Integer> seen = new HashSet<>();
            for (int i : order) {
                if (seen.add(i)) {
                    out.add(hits.get(i));
                }
            }
            for (int i = 0; i < hits.size(); i++) {
                if (!seen.contains(i)) {
                    out.add(hits.get(i));
                }
            }
            return out;
        } catch (RuntimeException e) {
            log.warn("knowledge rerank kept the merged order: {}", e.getMessage());
            return hits;
        }
    }

    private String model() {
        if (models == null) {
            return null;
        }
        return models.recommendedModel(TIER).or(() -> models.cheapest().map(ModelRouter.ModelChoice::model))
                .orElse(null);
    }

    static String prompt(String query, List<KnowledgeHit> hits) {
        StringBuilder sb = new StringBuilder("你是知识检索的重排器。请根据用户问题判断下面每个候选片段的相关程度，"
                + "从最相关到最不相关排序。\n只输出一个 JSON 数组，内容是从 1 开始的候选编号，例如 [2, 1, 3]，不要输出其他文字。\n");
        sb.append("用户问题：").append(query.strip()).append("\n候选：\n");
        for (int i = 0; i < hits.size(); i++) {
            KnowledgeHit h = hits.get(i);
            sb.append('[').append(i + 1).append("] 标题：").append(h.title() == null ? "" : h.title());
            if (h.locator() != null && !h.locator().isBlank()) {
                sb.append("；位置：").append(h.locator());
            }
            sb.append("；内容：").append(cut(h.snippet())).append('\n');
        }
        return sb.toString();
    }

    private static String cut(String text) {
        String clean = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        return clean.length() <= MAX_CANDIDATE_CHARS ? clean : clean.substring(0, MAX_CANDIDATE_CHARS) + "…";
    }

    /** The candidate numbers in the answer's JSON array, 1-based in the text, 0-based here; bad entries are dropped. */
    static List<Integer> parse(String answer, int count) {
        if (answer == null) {
            return List.of();
        }
        int open = answer.indexOf('[');
        int close = answer.lastIndexOf(']');
        if (open < 0 || close <= open) {
            return List.of();
        }
        try {
            JsonNode root = JSON.readTree(answer.substring(open, close + 1));
            if (!root.isArray()) {
                return List.of();
            }
            List<Integer> out = new ArrayList<>();
            for (JsonNode n : root) {
                if (n.canConvertToInt()) {
                    int i = n.asInt();
                    if (i >= 1 && i <= count) {
                        out.add(i - 1);
                    }
                }
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }
}
