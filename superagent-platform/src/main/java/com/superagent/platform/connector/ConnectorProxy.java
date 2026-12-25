package com.superagent.platform.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.core.connector.ConnectorAuthMethod;
import com.superagent.core.connector.ConnectorCredential;
import com.superagent.core.connector.McpServerSpec;
import com.superagent.core.security.AgentAction;
import com.superagent.core.security.AgentActionRecorder;
import com.superagent.core.security.ProtectedOperation;
import com.superagent.platform.security.ProtectedOperations;
import com.superagent.runtime.mcp.McpClient;
import com.superagent.runtime.mcp.McpToolDeniedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The platform-side proxy for the company's external MCP connectors (docs/superagent-agent-security.html §5.3, H2):
 * the CLI's MCP config points at {@code /mcp/connector/<id>} with its per-turn token and carries no external secret;
 * the proxy connects upstream with the delegate's credential (kept only in this process) and records every call in
 * {@code agent_action}. A shared-token connector serves read-only tools only; writes need the delegate's own
 * authorization. A connector that was revoked or disabled is refused on the next call.
 */
@Service
public class ConnectorProxy {

    private static final Logger log = LoggerFactory.getLogger(ConnectorProxy.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final ConnectorService connectors;
    private final McpClient mcp;
    private AgentActionRecorder actions; // null in tests: nothing recorded
    private ConnectorToolPermissions permissions; // null in tests: no engine -> denied unless the install says none
    private ProtectedOperations protectedOps; // null in tests: nothing recorded

    @Autowired(required = false)
    void setProtectedOps(ProtectedOperations protectedOps) {
        this.protectedOps = protectedOps;
    }

    public ConnectorProxy(ConnectorService connectors, McpClient mcp) {
        this.connectors = connectors;
        this.mcp = mcp;
    }

    @Autowired(required = false)
    void setActions(AgentActionRecorder actions) {
        this.actions = actions;
    }

    @Autowired(required = false)
    void setPermissions(ConnectorToolPermissions permissions) {
        this.permissions = permissions;
    }

    /** The upstream server's tools for {@code owner}; empty when the connector isn't usable for them now. */
    public List<JsonNode> listTools(String connectorId, String owner) throws IOException {
        McpServerSpec spec = spec(connectorId, owner);
        return mcp.listTools(spec, TIMEOUT);
    }

    /** Calls one upstream tool as {@code owner} (for {@code agentId}), after the shared-credential and permission rules. */
    public McpClient.ToolCallResult call(String connectorId, String owner, String agentId, String tool, JsonNode args)
            throws IOException {
        McpServerSpec spec = spec(connectorId, owner);
        boolean shared = sharedCredential(connectorId, owner);
        String access = AgentAction.WRITE;
        long maxResultBytes = 0;
        boolean needsApproval = false;
        try {
            for (JsonNode def : mcp.listTools(spec, TIMEOUT)) {
                if (tool.equals(def.path("name").asText())) {
                    access = def.path("annotations").path("readOnlyHint").asBoolean(false) ? AgentAction.READ : AgentAction.WRITE;
                    break;
                }
            }
            if (shared && !AgentAction.READ.equals(access)) {
                record(owner, connectorId, tool, access, AgentAction.DENIED, "shared credential: write tool not allowed",
                        AgentAction.SHARED);
                throw new McpToolDeniedException("共享凭据的连接器只能调用只读工具：" + tool + " 需要你本人的授权");
            }
            // Per-call authorization (M4): the permission engine decides, and its obligations must be carried out.
            com.superagent.core.permission.Decision decision = permissions == null
                    ? (com.superagent.permission.PermissionRequired.required()
                        ? com.superagent.core.permission.Decision.deny(
                            com.superagent.core.permission.Decision.SOURCE_BUILTIN, "权限引擎不可用，默认拒绝", null)
                        : com.superagent.core.permission.Decision.allow(
                            com.superagent.core.permission.Decision.SOURCE_BUILTIN, "未部署权限模块", null))
                    : permissions.decide(owner, agentId, connectorId, tool, access);
            if (!decision.allowed()) {
                record(owner, connectorId, tool, access, AgentAction.DENIED, clip(decision.reason()),
                        shared ? AgentAction.SHARED : AgentAction.PERSONAL);
                throw new McpToolDeniedException("没有权限调用 " + tool + "：" + decision.reason());
            }
            for (com.superagent.core.permission.Obligation o : decision.obligations()) {
                if (com.superagent.core.permission.Obligation.MAX_RESULT_BYTES.equals(o.type())
                        && o.value() instanceof Number n && n.longValue() > 0) {
                    maxResultBytes = n.longValue();
                } else if (com.superagent.core.permission.Obligation.REQUIRE_CONFIRM.equals(o.type())) {
                    // A person must confirm: the operation is recorded PENDING_APPROVAL and only runs after approval.
                    needsApproval = true;
                } else {
                    // An unknown obligation is refused (M4).
                    record(owner, connectorId, tool, access, AgentAction.DENIED,
                            "未执行的义务：" + o.type(), shared ? AgentAction.SHARED : AgentAction.PERSONAL);
                    throw new McpToolDeniedException("这个操作需要额外确认或条件（" + o.type() + "），当前无法执行：" + tool);
                }
            }
        } catch (IOException e) {
            record(owner, connectorId, tool, access, AgentAction.FAILED, e.getMessage(), shared ? AgentAction.SHARED : AgentAction.PERSONAL);
            throw e;
        }
        // A write has a side effect outside: it is written down first and claimed, never run unless that succeeded
        // (docs §5.4). A retry of the same call reuses the same operation key; one already done isn't sent again.
        String opId = null;
        if (!AgentAction.READ.equals(access) || needsApproval) {
            if (protectedOps == null) {
                // Fail closed: a write that can't be written down doesn't run (docs §5.4).
                record(owner, connectorId, tool, access, AgentAction.BLOCKED, "操作记录组件不可用，已拒绝执行",
                        shared ? AgentAction.SHARED : AgentAction.PERSONAL);
                throw new McpToolDeniedException("外部写操作未能记录，已拒绝执行：" + tool);
            }
            String opKey = "connector:" + connectorId + ":" + tool + ":" + owner + ":" + argsKey(args);
            ProtectedOperation op;
            try {
                op = protectedOps.open(opKey, null, null, owner, shared ? AgentAction.SHARED : AgentAction.PERSONAL,
                        "connector:" + connectorId + ":" + tool, connectorId, normalizedParams(args), null, needsApproval);
            } catch (RuntimeException e) {
                record(owner, connectorId, tool, access, AgentAction.BLOCKED, "操作记录写入失败：" + clip(e.getMessage()),
                        shared ? AgentAction.SHARED : AgentAction.PERSONAL);
                throw new McpToolDeniedException("外部写操作未能记录，已拒绝执行：" + tool);
            }
            if (!protectedOps.claim(op.id())) {
                if (ProtectedOperation.PENDING_APPROVAL.equals(op.status())) {
                    record(owner, connectorId, tool, access, AgentAction.DENIED,
                            "需要有人确认这次操作（待确认编号 " + op.id() + "）",
                            shared ? AgentAction.SHARED : AgentAction.PERSONAL);
                    throw new McpToolDeniedException("这个操作需要有人确认后才能执行（待确认操作编号 " + op.id()
                            + "），确认后可以重试：" + tool);
                }
                record(owner, connectorId, tool, access, AgentAction.DENIED,
                        "这次写操作已经执行过或结果未知（" + op.status() + "），不再重复发送",
                        shared ? AgentAction.SHARED : AgentAction.PERSONAL);
                throw new McpToolDeniedException("这次写操作已经执行过或结果未知，不再重复发送：" + tool);
            }
            opId = op.id();
        }
        try {
            McpClient.ToolCallResult r = mcp.callTool(spec, tool, args, TIMEOUT);
            if (maxResultBytes > 0 && r.text() != null && r.text().length() > maxResultBytes) {
                r = new McpClient.ToolCallResult(null, r.text().substring(0, (int) maxResultBytes));
            }
            if (opId != null) {
                protectedOps.succeed(opId, null, "ok");
            }
            record(owner, connectorId, tool, access, AgentAction.OK, null,
                    shared ? AgentAction.SHARED : AgentAction.PERSONAL);
            return r;
        } catch (McpToolDeniedException e) {
            if (opId != null) {
                protectedOps.fail(opId, clip(e.getMessage()));
            }
            record(owner, connectorId, tool, access, AgentAction.DENIED, clip(e.getMessage()),
                    shared ? AgentAction.SHARED : AgentAction.PERSONAL);
            throw e;
        } catch (IOException | RuntimeException e) {
            if (opId != null) {
                boolean timeout = e instanceof java.net.SocketTimeoutException
                        || (e.getMessage() != null && e.getMessage().toLowerCase(java.util.Locale.ROOT).contains("timed out"));
                if (timeout) {
                    protectedOps.unknown(opId, clip(e.getMessage()));
                } else {
                    protectedOps.fail(opId, clip(e.getMessage()));
                }
            }
            record(owner, connectorId, tool, access, AgentAction.FAILED, clip(e.getMessage()),
                    shared ? AgentAction.SHARED : AgentAction.PERSONAL);
            throw e;
        }
    }

    /** A stable id for the same call's arguments: the protected operation row is the same on a retry. */
    private static String argsKey(JsonNode args) {
        try {
            String canon = args == null ? "" : args.toString();
            byte[] d = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canon.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 12; i++) {
                hex.append(String.format("%02x", d[i]));
            }
            return hex.toString();
        } catch (RuntimeException | java.security.NoSuchAlgorithmException e) {
            return String.valueOf(args == null ? 0 : args.hashCode());
        }
    }

    /** The call's parameters for the record, with secret-looking fields masked (no token is ever kept). */
    private static String normalizedParams(JsonNode args) {
        if (args == null || args.isNull()) {
            return null;
        }
        try {
            if (args.isObject()) {
                com.fasterxml.jackson.databind.node.ObjectNode copy =
                        ((com.fasterxml.jackson.databind.node.ObjectNode) args).deepCopy();
                java.util.Iterator<java.util.Map.Entry<String, JsonNode>> it = copy.fields();
                while (it.hasNext()) {
                    java.util.Map.Entry<String, JsonNode> e = it.next();
                    String k = e.getKey().toLowerCase(java.util.Locale.ROOT);
                    if (k.contains("token") || k.contains("secret") || k.contains("password") || k.contains("key")
                            || k.contains("authorization") || k.contains("credential")) {
                        e.setValue(new com.fasterxml.jackson.databind.node.TextNode("***"));
                    }
                }
                return copy.toString();
            }
            return args.toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private McpServerSpec spec(String connectorId, String owner) throws IOException {
        return connectors.specFor(connectorId, owner).orElseThrow(() ->
                new McpToolDeniedException("连接器不可用或已撤销：" + connectorId));
    }

    /** Whether the call goes out with the company's shared token rather than the delegate's own authorization. */
    private boolean sharedCredential(String connectorId, String owner) {
        return connectors.authMethod(connectorId)
                .map(m -> m == ConnectorAuthMethod.NONE || m == ConnectorAuthMethod.SHARED_TOKEN
                        || (m == ConnectorAuthMethod.SHARED_AND_PERSONAL
                            && connectors.usesSharedCredential(connectorId, owner)))
                .orElse(true);
    }

    private void record(String owner, String connectorId, String tool, String access, String outcome, String reason,
                        String credential) {
        if (actions == null) {
            return;
        }
        try {
            actions.record(new AgentAction(UUID.randomUUID().toString(), Instant.now(), owner, null, "mcp", null, null,
                    null, "connector:" + connectorId, tool, access, null, outcome, reason, credential));
        } catch (RuntimeException e) {
            log.debug("agent action not recorded for connector {} {}: {}", connectorId, tool, e.toString());
        }
    }

    private static String clip(String v) {
        return v == null ? null : v.length() <= 500 ? v : v.substring(0, 500);
    }
}
