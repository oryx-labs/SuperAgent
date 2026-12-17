package com.superagent.docs;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.core.knowledge.DocSpaceSource;
import com.superagent.core.knowledge.KnowledgeAuthRequiredException;
import com.superagent.platform.connector.ConnectorService;
import com.superagent.platform.connector.FeishuDocsOAuthClient;
import com.superagent.platform.integration.IntegrationService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Feishu / Lark cloud documents as a sync source: the administrator picks folders (or the personal root), and the
 * sync reads the docx files inside them, recursively, as the user who set the sync up. Nothing is queried per
 * search once synced. Only {@code docx} files carry text we can index; sheets, bitables and other kinds are skipped.
 */
@Component
public class FeishuDocSpaceSource implements DocSpaceSource {

    public static final String ID = "feishu";
    private static final int MAX_DEPTH = 4;
    private static final int MAX_DOCS = 500;
    private static final int PAGE_SIZE = 50;

    private final ConnectorService connectors;
    private final FeishuDocsOAuthClient oauth;
    private final IntegrationService integrations;
    private final DocApi api = new DocApi("飞书");

    public FeishuDocSpaceSource(ConnectorService connectors, FeishuDocsOAuthClient oauth,
                                IntegrationService integrations) {
        this.connectors = connectors;
        this.oauth = oauth;
        this.integrations = integrations;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String label() {
        return "飞书 / Lark 云文档";
    }

    @Override
    public List<Space> spaces(String owner) throws IOException {
        Map<String, String> auth = auth(owner);
        String base = oauth.base();
        List<Space> out = new ArrayList<>();
        out.add(new Space("", "我的空间"));
        for (JsonNode f : filesPage(base, auth, "", null).path("files")) {
            if ("folder".equals(f.path("type").asText())) {
                out.add(new Space(f.path("token").asText(), f.path("name").asText("（未命名）")));
            }
        }
        return out;
    }

    @Override
    public List<DocEntry> list(String owner, String space) throws IOException {
        Map<String, String> auth = auth(owner);
        String token = folderToken(space);
        String base = oauth.base();
        Map<String, DocEntry> docs = new LinkedHashMap<>();
        Set<String> seenFolders = new LinkedHashSet<>();
        walk(base, auth, token, 0, docs, seenFolders);
        return List.copyOf(docs.values());
    }

    @Override
    public String read(String owner, String space, DocEntry doc) throws IOException {
        Map<String, String> auth = auth(owner);
        JsonNode data = api.send("GET", oauth.base() + "/open-apis/docx/v1/documents/"
                + URLEncoder.encode(doc.id(), StandardCharsets.UTF_8) + "/raw_content", auth, null);
        return data.path("data").path("content").asText("");
    }

    private void walk(String base, Map<String, String> auth, String folder, int depth, Map<String, DocEntry> docs,
                      Set<String> seenFolders) throws IOException {
        if (depth > MAX_DEPTH || docs.size() >= MAX_DOCS || !seenFolders.add(folder)) {
            return;
        }
        String pageToken = null;
        do {
            JsonNode data = filesPage(base, auth, folder, pageToken);
            for (JsonNode f : data.path("files")) {
                String type = f.path("type").asText();
                String token = f.path("token").asText("");
                if (token.isBlank()) {
                    continue;
                }
                if ("folder".equals(type)) {
                    walk(base, auth, token, depth + 1, docs, seenFolders);
                } else if ("docx".equals(type) && docs.size() < MAX_DOCS) {
                    docs.putIfAbsent(token, new DocEntry(token, f.path("name").asText("（无标题）"),
                            marker(f), updatedAt(f)));
                }
            }
            pageToken = data.path("has_more").asBoolean(false) ? data.path("next_page_token").asText(null) : null;
        } while (pageToken != null && !pageToken.isBlank());
    }

    private JsonNode filesPage(String base, Map<String, String> auth, String folder, String pageToken) {
        StringBuilder url = new StringBuilder(base + "/open-apis/drive/v1/files?page_size=" + PAGE_SIZE
                + "&order_by=EditedTime&direction=DESC");
        if (folder != null && !folder.isBlank()) {
            url.append("&folder_token=").append(URLEncoder.encode(folder, StandardCharsets.UTF_8));
        }
        if (pageToken != null && !pageToken.isBlank()) {
            url.append("&page_token=").append(URLEncoder.encode(pageToken, StandardCharsets.UTF_8));
        }
        return api.send("GET", url.toString(), auth, null).path("data");
    }

    /** A folder link or token as a folder token; empty for the personal root. */
    static String folderToken(String space) {
        if (space == null) {
            return "";
        }
        String s = space.strip();
        if (s.endsWith("/folder/" )) {
            return "";
        }
        int at = s.lastIndexOf("/folder/");
        if (at >= 0) {
            s = s.substring(at + "/folder/".length());
            int cut = s.indexOf('?');
            if (cut >= 0) {
                s = s.substring(0, cut);
            }
            cut = s.indexOf('#');
            if (cut >= 0) {
                s = s.substring(0, cut);
            }
        }
        return s.strip();
    }

    /** The file's edit time as the change marker; a missing one is no marker, so it is read every time. */
    static String marker(JsonNode file) {
        String t = file.path("modified_time").asText("");
        return t.isBlank() ? null : t;
    }

    static Instant updatedAt(JsonNode file) {
        String t = file.path("modified_time").asText("");
        if (t.isBlank()) {
            return null;
        }
        try {
            long v = Long.parseLong(t.strip());
            return v > 100_000_000_000L ? Instant.ofEpochMilli(v) : Instant.ofEpochSecond(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Map<String, String> auth(String owner) throws IOException {
        if (!integrations.ready(IntegrationService.FEISHU)) {
            throw new IOException("公司的飞书应用还没配置");
        }
        String token = connectors.userToken(ConnectorService.FEISHU_DOCS_ID, owner)
                .orElseThrow(() -> new KnowledgeAuthRequiredException("还没在「连接」页授权飞书文档"));
        return Map.of("Authorization", "Bearer " + token);
    }
}
