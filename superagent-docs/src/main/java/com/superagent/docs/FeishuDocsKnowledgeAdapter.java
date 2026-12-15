package com.superagent.docs;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.core.knowledge.KnowledgeAdapter;
import com.superagent.core.knowledge.KnowledgeAuthRequiredException;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.platform.connector.ConnectorService;
import com.superagent.platform.connector.FeishuDocsOAuthClient;
import com.superagent.platform.integration.IntegrationService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Feishu / Lark cloud documents as a knowledge base, searched live as the person asking, with the authorisation
 * they gave on the Connectors page (the one the agents' Feishu document tools use): whatever they can open, nothing
 * more, nothing copied here. The first few new-style documents are read for a snippet around the query.
 */
@Component
public class FeishuDocsKnowledgeAdapter implements KnowledgeAdapter {

    public static final String TYPE = "feishu_docs";
    private static final int READ_FOR_SNIPPET = 3;
    private static final int SNIPPET = 300;

    private final ConnectorService connectors;
    private final FeishuDocsOAuthClient oauth;
    private final IntegrationService integrations;
    private final DocApi api = new DocApi("飞书");

    public FeishuDocsKnowledgeAdapter(ConnectorService connectors, FeishuDocsOAuthClient oauth,
                                      IntegrationService integrations) {
        this.connectors = connectors;
        this.oauth = oauth;
        this.integrations = integrations;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String label() {
        return "飞书 / Lark 云文档";
    }

    @Override
    public Access access() {
        return Access.CONNECTOR;
    }

    @Override
    public boolean needsEndpoint() {
        return false;
    }

    @Override
    public boolean authorised(String owner) {
        return integrations.ready(IntegrationService.FEISHU)
                && connectors.userToken(ConnectorService.FEISHU_DOCS_ID, owner).isPresent();
    }

    @Override
    public List<KnowledgeHit> search(KnowledgeBase base, KnowledgeSearchQuery query, String credential)
            throws IOException {
        if (!integrations.ready(IntegrationService.FEISHU)) {
            throw new IOException("公司的飞书应用还没配置");
        }
        String token = connectors.userToken(ConnectorService.FEISHU_DOCS_ID, query.owner())
                .orElseThrow(() -> new KnowledgeAuthRequiredException("还没在「连接」页授权飞书文档"));
        Map<String, String> auth = Map.of("Authorization", "Bearer " + token);
        String host = oauth.base();
        JsonNode docs = api.send("POST", host + "/open-apis/suite/docs-api/search/object", auth,
                DocApi.JSON.createObjectNode().put("search_key", query.query()).put("count", Math.min(query.limit(), 20))
                        .put("offset", 0)).path("data").path("docs_entities");
        List<KnowledgeHit> hits = new ArrayList<>();
        int read = 0;
        for (JsonNode d : docs) {
            String id = d.path("docs_token").asText("");
            String kind = d.path("docs_type").asText("");
            if (id.isBlank()) {
                continue;
            }
            String snippet = "";
            if ("docx".equals(kind) && read < READ_FOR_SNIPPET) {
                read++;
                snippet = snippet(api.send("GET", host + "/open-apis/docx/v1/documents/" + id + "/raw_content", auth, null)
                        .path("data").path("content").asText(""), query.query());
            }
            hits.add(new KnowledgeHit(base.id(), base.name(), "feishu_" + (kind.isBlank() ? "doc" : kind),
                    TYPE + ":" + id, d.path("title").asText("（无标题）"), null, snippet,
                    "docx".equals(kind) ? link(id) : null, null, 1.0));
        }
        return hits;
    }

    /** The text around the first place the query occurs (or the opening, when it doesn't literally). */
    static String snippet(String text, String query) {
        String clean = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        if (clean.isEmpty()) {
            return "";
        }
        int at = clean.toLowerCase(Locale.ROOT).indexOf(query.strip().toLowerCase(Locale.ROOT));
        int from = at < 0 ? 0 : Math.max(0, at - SNIPPET / 2);
        int to = Math.min(clean.length(), from + SNIPPET);
        return (from > 0 ? "…" : "") + clean.substring(from, to) + (to < clean.length() ? "…" : "");
    }

    private String link(String id) {
        boolean lark = IntegrationService.FEISHU_DOMAIN_LARK.equals(
                integrations.value(IntegrationService.FEISHU, "domain").orElse(null));
        return (lark ? "https://www.larksuite.com/docx/" : "https://www.feishu.cn/docx/") + id;
    }
}
