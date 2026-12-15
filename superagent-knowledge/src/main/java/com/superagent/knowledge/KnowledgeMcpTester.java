package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.core.knowledge.KnowledgeAdapter;
import com.superagent.core.knowledge.KnowledgeAuthMode;
import com.superagent.core.knowledge.KnowledgeAuthRequiredException;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseKind;
import com.superagent.core.knowledge.KnowledgeBaseStore;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/**
 * Tests an external knowledge base as the person testing: an MCP server through {@link McpKnowledgeClient}
 * (handshake, tools/list, a search tool must be offered), a code adapter with one real search. The outcome is written
 * back as the base's health.
 */
@Service
public class KnowledgeMcpTester {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeMcpTester.class);

    private final KnowledgeBaseStore store;
    private final McpKnowledgeClient client;
    private final KnowledgeAdapters adapters;
    private final KnowledgeCredentialService credentials;

    public KnowledgeMcpTester(KnowledgeBaseStore store, McpKnowledgeClient client, KnowledgeAdapters adapters,
                              KnowledgeCredentialService credentials) {
        this.store = store;
        this.client = client;
        this.adapters = adapters;
        this.credentials = credentials;
    }

    /** Runs the test as {@code owner} (a per-person base is tested with that person's own authorisation). */
    public KnowledgeBase test(KnowledgeBase base, String owner) {
        if (base.kind() == KnowledgeBaseKind.BUILTIN) {
            return save(base, "ok", null);
        }
        if (base.kind() == KnowledgeBaseKind.ADAPTER) {
            return testAdapter(base, owner);
        }
        try {
            List<JsonNode> tools = client.listTools(base, owner);
            String tool = McpKnowledgeClient.pickTool(tools, client.configuredTool(base));
            if (tool == null) {
                return save(base, "error",
                        "这个 MCP 服务没有检索工具（可用 search / knowledge_search，或在配置里指定 tool）");
            }
            return save(base, "ok", null);
        } catch (McpAuthRequiredException e) {
            return save(base, "auth", e.getMessage());
        } catch (Exception e) {
            log.info("MCP test for knowledge base {} failed: {}", base.id(), e.getMessage());
            return save(base, "error", message(e));
        }
    }

    /** One real search as the person testing: proves the address, the way in and the answer's shape at once. */
    private KnowledgeBase testAdapter(KnowledgeBase base, String owner) {
        KnowledgeAdapter adapter = adapters.of(base).orElse(null);
        if (adapter == null) {
            return save(base, "error", "这个适配器没有安装：" + KnowledgeAdapters.typeOf(base.config()));
        }
        if (!credentials.canSearch(owner, base)) {
            return save(base, "auth", base.authMode() == KnowledgeAuthMode.CONNECTOR
                    ? "测试的人还没在「连接」页授权这个连接器" : "测试的人还没授权这个知识库");
        }
        try {
            adapter.search(base, new KnowledgeSearchQuery("test", List.of(), List.of(), owner, null, null, 1),
                    credentials.credential(base, owner).orElse(null));
            return save(base, "ok", null);
        } catch (KnowledgeAuthRequiredException e) {
            return save(base, "auth", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return save(base, "error", "已取消");
        } catch (Exception e) {
            log.info("adapter test for knowledge base {} failed: {}", base.id(), e.getMessage());
            return save(base, "error", message(e));
        }
    }

    private KnowledgeBase save(KnowledgeBase base, String health, String error) {
        return store.save(base.withHealth(health, error, Instant.now()));
    }

    private static String message(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return m.length() <= 500 ? m : m.substring(0, 500) + "…";
    }
}
