package com.superagent.web.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.SpanHandle;
import com.superagent.core.observability.SpanRecorder;
import com.superagent.core.tenant.TenantContext;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.runtime.mcp.McpToolException;
import com.superagent.runtime.mcp.McpToolProvider;
import com.superagent.runtime.mcp.McpToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * SuperAgent's own MCP server. It speaks the MCP Streamable-HTTP transport by hand: JSON-RPC 2.0
 * over a single {@code POST /mcp}, each request answered with one {@code application/json} response
 * (no server-initiated stream, so {@code GET /mcp} is 405).
 *
 * <p>The tools themselves come from {@link McpToolProvider}s in each module. Every call carries a
 * per-turn bearer token from {@link McpGrants}; its grant's kind (chat / task / SuperAgent round)
 * decides which providers' tools the run sees, and the user they act for.
 */
@RestController
public class McpController {

    private static final Logger log = LoggerFactory.getLogger(McpController.class);
    private static final String PROTOCOL_VERSION = "2024-11-05";
    // A reproducible estimate for the actual serialized MCP tool definitions. The target model may use a different
    // tokenizer, and CLI-provided tools / prompts are not included in this count.
    private static final com.knuddels.jtokkit.api.Encoding TOOL_ENCODING =
            com.knuddels.jtokkit.Encodings.newLazyEncodingRegistry()
                    .getEncoding(com.knuddels.jtokkit.api.EncodingType.CL100K_BASE);

    private final McpGrants grants;
    private final List<McpToolProvider> providers;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SpanRecorder observability;
    private final ObjectMapper mapper = new ObjectMapper();
    private boolean compactChat;
    private com.superagent.core.security.AgentActionRecorder actions; // null in tests: nothing recorded

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setActions(com.superagent.core.security.AgentActionRecorder actions) {
        this.actions = actions;
    }

    @org.springframework.beans.factory.annotation.Value("${superagent.mcp.compact-chat:true}")
    void setCompactChat(boolean enabled) { compactChat = enabled; }

    private boolean compact(McpGrants.Grant grant) {
        return compactChat && (grant.kind() == McpGrants.Kind.CHAT
                || grant.kind() == McpGrants.Kind.SUPER && grant.sessionId() != null);
    }

    private com.superagent.platform.connector.ConnectorProxy connectorProxy; // null in tests: no external connectors

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setConnectorProxy(com.superagent.platform.connector.ConnectorProxy connectorProxy) {
        this.connectorProxy = connectorProxy;
    }

    public McpController(McpGrants grants, List<McpToolProvider> providers) {
        this.grants = grants;
        this.providers = providers;
    }

    @GetMapping("/mcp")
    public ResponseEntity<Void> noStream() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).build(); // no server-initiated SSE
    }

    @PostMapping(value = "/mcp", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<JsonNode> rpc(@RequestBody JsonNode body,
                                        @RequestHeader(value = "Authorization", required = false) String authorization) {
        String credential = authorization != null && authorization.startsWith("Bearer ")
                ? authorization.substring(7).trim() : null;
        McpGrants.Grant grant = grants.find(credential).orElse(null);
        if (grant == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String method = body.path("method").asText("");
        JsonNode id = body.get("id");
        // Notifications (no id) get acknowledged with 202 and no body.
        if (id == null || id.isNull()) {
            return ResponseEntity.accepted().build();
        }
        try {
            // The endpoint is open (the token authenticates), so no company was set for the request: the run's is.
            return TenantContext.call(grants.companyOf(grant), () -> switch (method) {
                case "initialize" -> ok(id, initializeResult());
                case "ping" -> ok(id, mapper.createObjectNode());
                case "tools/list" -> ok(id, toolsList(grant));
                case "tools/call" -> ok(id, callTool(grant, body.path("params")));
                default -> error(id, -32601, "Method not found: " + method);
            });
        } catch (McpToolException e) {
            return ok(id, textContent("错误：" + e.getMessage(), true)); // tool-level error, not a protocol error
        } catch (Exception e) {
            log.warn("mcp method {} failed", method, e);
            return error(id, -32603, "Internal error: " + e.getMessage());
        }
    }

    /**
     * The platform's Connector proxy (docs/superagent-agent-security.html §5.3): one endpoint per connector, the
     * CLI's MCP config points here with its per-turn token and carries no external secret. The proxy connects
     * upstream with the delegate's credential and records every call in {@code agent_action}.
     */
    @PostMapping(value = "/mcp/connector/{connector}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<JsonNode> connectorRpc(@org.springframework.web.bind.annotation.PathVariable("connector") String connector,
                                                 @RequestBody JsonNode body,
                                                 @RequestHeader(value = "Authorization", required = false) String authorization) {
        String credential = authorization != null && authorization.startsWith("Bearer ")
                ? authorization.substring(7).trim() : null;
        McpGrants.Grant grant = grants.find(credential).orElse(null);
        if (grant == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String method = body.path("method").asText("");
        JsonNode id = body.get("id");
        if (id == null || id.isNull()) {
            return ResponseEntity.accepted().build();
        }
        if (connectorProxy == null) {
            return error(id, -32603, "Connector proxy is not available");
        }
        try {
            return TenantContext.call(grants.companyOf(grant), () -> switch (method) {
                case "initialize" -> ok(id, initializeResult());
                case "ping" -> ok(id, mapper.createObjectNode());
                case "tools/list" -> {
                    ArrayNode tools = mapper.createArrayNode();
                    try {
                        connectorProxy.listTools(connector, grant.owner()).forEach(tools::add);
                    } catch (java.io.IOException e) {
                        throw new McpToolException(e.getMessage() == null ? "连接上游失败" : e.getMessage());
                    }
                    ObjectNode result = mapper.createObjectNode();
                    result.set("tools", tools);
                    yield ok(id, result);
                }
                case "tools/call" -> {
                    JsonNode params = body.path("params");
                    com.superagent.runtime.mcp.McpClient.ToolCallResult r;
                    try {
                        r = connectorProxy.call(connector, grant.owner(), grant.agentId(),
                                params.path("name").asText(""), params.path("arguments"));
                    } catch (java.io.IOException e) {
                        throw new McpToolException(e.getMessage() == null ? "连接上游失败" : e.getMessage());
                    }
                    String text = r.text() != null ? r.text()
                            : r.structuredContent() == null ? "" : r.structuredContent().toString();
                    yield ok(id, textContent(text, false));
                }
                default -> error(id, -32601, "Method not found: " + method);
            });
        } catch (McpToolException e) {
            return ok(id, textContent("错误：" + e.getMessage(), true));
        } catch (Exception e) {
            log.warn("mcp connector {} method {} failed", connector, method, e);
            return error(id, -32603, "Internal error: " + e.getMessage());
        }
    }

    private List<McpToolProvider> providersFor(McpGrants.Grant grant) {
        return providers.stream().filter(p -> p.kinds().contains(grant.kind()) && p.offeredTo(grant)).toList();
    }

    private ObjectNode toolsList(McpGrants.Grant grant) {
        ArrayNode tools = mapper.createArrayNode();
        providersFor(grant).forEach(p -> p.tools(grant).forEach(t -> {
            // A turn is given a slice of the tools (the chat loads the rest only when the message asks for that work).
            if (grant.offers(t.path("name").asText(""))) {
                tools.add(t);
            }
        }));
        sortTools(tools);
        if (grant.kind() == McpGrants.Kind.CHAT || (grant.kind() == McpGrants.Kind.SUPER && grant.sessionId() != null)) {
            String serialized = tools.toString();
            log.info("chat MCP tool baseline: count={}, bytes={}, cl100k_tokens={} (platform MCP only)",
                    tools.size(), serialized.getBytes(java.nio.charset.StandardCharsets.UTF_8).length,
                    TOOL_ENCODING.countTokens(serialized));
        }
        ObjectNode result = mapper.createObjectNode();
        if (compact(grant)) {
            StringBuilder catalog = new StringBuilder("平台内部操作。op 使用下面的操作名；args 为对象。先用 op=describe,args={name:操作名} 获取参数定义，再执行。操作目录：");
            tools.forEach(t -> catalog.append('\n').append(t.path("name").asText()).append(": ")
                    .append(t.path("description").asText().split("[。\\n]", 2)[0]));
            var entry = com.superagent.runtime.mcp.McpTools.tool("internal", catalog.toString(),
                    com.superagent.runtime.mcp.McpTools.props(
                            com.superagent.runtime.mcp.McpTools.req("op", "string", "操作名或 describe"),
                            com.superagent.runtime.mcp.McpTools.req("args", "object", "操作参数")), "op", "args");
            ArrayNode compact = mapper.createArrayNode().add(entry);
            log.info("chat MCP compact baseline: count=1, cl100k_tokens={}", TOOL_ENCODING.countTokens(compact.toString()));
            result.set("tools", compact);
            return result;
        }
        result.set("tools", tools);
        return result;
    }

    /** The tools in name order: the same grant must serialize to the same bytes, or every run starts a new cache. */
    private static void sortTools(ArrayNode tools) {
        List<JsonNode> sorted = new java.util.ArrayList<>();
        tools.forEach(sorted::add);
        sorted.sort(java.util.Comparator.comparing(t -> t.path("name").asText("")));
        tools.removeAll();
        sorted.forEach(tools::add);
    }

    private ObjectNode callTool(McpGrants.Grant grant, JsonNode params) {
        String name = params.path("name").asText("");
        if (compact(grant) && "internal".equals(name)) {
            JsonNode input = params.path("arguments");
            String op = input.path("op").asText("");
            JsonNode args = input.path("args");
            if (!args.isObject()) throw new McpToolException("args 必须是对象");
            if ("describe".equals(op)) {
                String target = args.path("name").asText("");
                if (!grant.offers(target)) throw new McpToolException("此操作没有授权：" + target);
                JsonNode definition = providersFor(grant).stream().flatMap(p -> p.tools(grant).stream())
                        .filter(t -> target.equals(t.path("name").asText())).findFirst()
                        .orElseThrow(() -> new McpToolException("Unknown operation: " + target));
                return textContent(definition.toString(), false);
            }
            ObjectNode forwarded = mapper.createObjectNode().put("name", op);
            forwarded.set("arguments", args);
            // Resolve through the original grant and provider checks; the wrapper grants no additional authority.
            if ("internal".equals(op)) throw new McpToolException("不允许递归调用入口");
            return callTool(grant, forwarded);
        }
        if (!grant.offers(name)) {
            throw new McpToolException("这个工具这次没有带过来：" + name); // not listed for this turn
        }
        // The execution's security context (docs §5.1): its scope must allow this tool as well as the grant.
        com.superagent.core.security.RunContext context = grants.contextOf(grant);
        if (context == null) {
            java.util.Set<String> scope = grant.tools() == null
                    ? com.superagent.core.security.RunContext.ANY : grant.tools();
            context = new com.superagent.core.security.RunContext(grants.companyOf(grant), grant.owner(),
                    com.superagent.core.security.RunContext.CREDENTIAL_COMPANY, grant.agentId(), grant.taskId(),
                    null, null, scope);
        }
        if (!context.allows(name)) {
            throw new McpToolException("这个工具不在本次执行的授权范围内：" + name);
        }
        McpToolProvider provider = providersFor(grant).stream().filter(p -> p.handles(name)).findFirst()
                .orElseThrow(() -> new McpToolException("Unknown tool: " + name));
        SpanHandle span = observability == null ? null : observability.startSpan(new ObsSpan(
                UUID.randomUUID().toString(), traceId(grant), null, ObsKind.MCP, name, null, 1, Instant.now(), null,
                ObsStatus.RUNNING, null, null, null, null, null, null, null, null,
                Map.of("mcp.tool", name, "mcp.grant", grant.kind().name()), 1));
        try {
            McpToolResult r = provider.call(grant, name, params.path("arguments"));
            if (span != null) {
                span.attribute("mcp.error", r.error());
                span.end(r.error() ? ObsStatus.ERROR : ObsStatus.OK);
            }
            recordAction(grant, provider, name, params.path("arguments"),
                    r.error() ? com.superagent.core.security.AgentAction.FAILED : com.superagent.core.security.AgentAction.OK,
                    r.error() ? clip(r.text(), 500) : null);
            return textContent(r.text(), r.error());
        } catch (RuntimeException e) {
            if (span != null) {
                span.error(e.getClass().getSimpleName());
                span.end(ObsStatus.ERROR);
            }
            String message = e.getMessage() == null ? "" : e.getMessage();
            // Refusals are typed (McpToolDeniedException, ForbiddenException): never inferred from the wording.
            String outcome = e instanceof com.superagent.runtime.mcp.McpToolDeniedException
                    || e instanceof com.superagent.core.error.ForbiddenException
                    ? com.superagent.core.security.AgentAction.DENIED
                    : com.superagent.core.security.AgentAction.FAILED;
            recordAction(grant, provider, name, params.path("arguments"), outcome, clip(message, 500));
            throw e;
        }
    }

    /** Records an outside-system tool call in {@code agent_action}; never fails the call it describes. */
    private void recordAction(McpGrants.Grant grant, McpToolProvider provider, String tool, JsonNode args,
                              String outcome, String reason) {
        if (actions == null || provider.system() == null) {
            return;
        }
        try {
            actions.record(new com.superagent.core.security.AgentAction(UUID.randomUUID().toString(), Instant.now(),
                    grant.owner(), grant.agentId(), grant.kind().name().toLowerCase(java.util.Locale.ROOT),
                    grant.sessionId(), grant.taskId(), null, provider.system(), tool, provider.access(tool),
                    clip(provider.target(tool, args), 255), outcome, reason, provider.credential()));
        } catch (RuntimeException e) {
            log.debug("agent action not recorded ({} {}): {}", provider.system(), tool, e.toString());
        }
    }

    private static String clip(String v, int max) {
        if (v == null) {
            return null;
        }
        return v.length() <= max ? v : v.substring(0, max);
    }

    private ObjectNode initializeResult() {
        ObjectNode result = mapper.createObjectNode();
        result.put("protocolVersion", PROTOCOL_VERSION);
        ObjectNode caps = result.putObject("capabilities");
        caps.putObject("tools");
        ObjectNode info = result.putObject("serverInfo");
        info.put("name", "superagent");
        info.put("version", "0.1.0");
        return result;
    }

    private static String traceId(McpGrants.Grant grant) {
        if (grant.taskId() != null && !grant.taskId().isBlank()) {
            return "task:" + grant.taskId();
        }
        if (grant.sessionId() != null) {
            return "turn:" + grant.sessionId() + (grant.messageId() == null ? "" : ":" + grant.messageId());
        }
        return "mcp:" + (grant.owner() == null ? "unknown" : grant.owner());
    }

    private ObjectNode textContent(String text, boolean isError) {
        ObjectNode result = mapper.createObjectNode();
        ArrayNode content = result.putArray("content");
        ObjectNode block = content.addObject();
        block.put("type", "text");
        block.put("text", text);
        result.put("isError", isError);
        return result;
    }

    private ResponseEntity<JsonNode> ok(JsonNode id, JsonNode result) {
        ObjectNode resp = mapper.createObjectNode();
        resp.put("jsonrpc", "2.0");
        resp.set("id", id);
        resp.set("result", result);
        return ResponseEntity.ok(resp);
    }

    private ResponseEntity<JsonNode> error(JsonNode id, int code, String message) {
        ObjectNode resp = mapper.createObjectNode();
        resp.put("jsonrpc", "2.0");
        resp.set("id", id);
        ObjectNode err = resp.putObject("error");
        err.put("code", code);
        err.put("message", message);
        return ResponseEntity.ok(resp);
    }
}
