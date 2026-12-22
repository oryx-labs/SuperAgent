package com.superagent.companymcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.api.companymcp.CompanyMcpDtos;
import com.superagent.core.companymcp.CompanyMcpConfirmation;
import com.superagent.core.companymcp.CompanyMcpConfirmationStore;
import com.superagent.core.companymcp.CompanyMcpOperation;
import com.superagent.core.companymcp.CompanyMcpOperationStore;
import com.superagent.core.companymcp.CompanyMcpSystem;
import com.superagent.core.companymcp.CompanyMcpSystemStore;
import com.superagent.core.error.ConflictException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.proxyconfirm.ConfirmType;
import com.superagent.core.proxyconfirm.ProxyConfirmGate;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.runtime.mcp.McpToolException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Write and destructive company MCP calls need their initiator's confirmation before anything is sent
 * (docs/superagent-company-mcp.html §5.10): the platform raises a confirmation card, the tool call waits until the
 * person confirms, cancels or the card expires. In a task or a background run a write may instead be confirmed by
 * the initiator's "confirm for me" rule (never a destructive one), through the existing proxy-confirm gate.
 * A confirmation is for exactly this turn's, operation's and arguments' call, within its expiry.
 */
@Service
public class CompanyMcpConfirmations {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final CompanyMcpConfirmationStore store;
    private final CompanyMcpSystemStore systems;
    private final CompanyMcpOperationStore operations;
    private ProxyConfirmGate proxyGate; // null in tests: nothing is confirmed for anyone

    @Value("${superagent.company-mcp.confirm-timeout-seconds:300}")
    private long waitSeconds = 300;
    @Value("${superagent.company-mcp.confirm-trust-seconds:300}")
    private long trustSeconds = 300;
    @Value("${superagent.company-mcp.confirm-poll-millis:250}")
    private long pollMillis = 250;

    public CompanyMcpConfirmations(CompanyMcpConfirmationStore store, CompanyMcpSystemStore systems,
                                   CompanyMcpOperationStore operations) {
        this.store = store;
        this.systems = systems;
        this.operations = operations;
    }

    @Autowired(required = false)
    void setProxyGate(ProxyConfirmGate gate) {
        this.proxyGate = gate;
    }

    // tests
    void setTimings(long waitSeconds, long trustSeconds, long pollMillis) {
        this.waitSeconds = waitSeconds;
        this.trustSeconds = trustSeconds;
        this.pollMillis = pollMillis;
    }

    /** Who confirmed a call, or why it was refused; {@code confirmed} false means do not send anything. */
    public record Outcome(boolean confirmed, String confirmedBy, String reason) {
        static Outcome yes(String by) {
            return new Outcome(true, by, null);
        }

        static Outcome no(String reason) {
            return new Outcome(false, null, reason);
        }
    }

    /**
     * Ensures this write / destructive call is confirmed; blocks until the initiator decides or the card expires.
     * Safe to call for read tools too (returns at once). Throws {@link McpToolException} only for a broken state.
     */
    public Outcome require(McpGrants.Grant grant, CompanyMcpSystem system, CompanyMcpOperation op, JsonNode args) {
        if (CompanyMcpOperation.RISK_READ.equals(op.risk())) {
            return Outcome.yes(null);
        }
        String requester = grant.owner();
        if (requester == null || requester.isBlank()) {
            return Outcome.no("这次运行没有发起人，写操作需要有人确认");
        }
        String scopeKey = scopeKey(grant);
        String argsHash = argsHash(args);
        Instant now = Instant.now();
        Optional<CompanyMcpConfirmation> existing = store.findLatest(scopeKey, op.id(), argsHash, requester);
        if (existing.isPresent()) {
            CompanyMcpConfirmation c = existing.get();
            if (c.status() == CompanyMcpConfirmation.Status.CONFIRMED && !c.expired(now)) {
                return Outcome.yes(c.decidedBy()); // same call already confirmed in this turn
            }
            if (c.status() == CompanyMcpConfirmation.Status.PENDING && !c.expired(now)) {
                return await(c);
            }
        }
        if (background(grant) && CompanyMcpOperation.RISK_WRITE.equals(op.risk()) && proxyGate != null) {
            var d = proxyGate.decide(requester, null, ConfirmType.COMPANY_MCP_WRITE, "company_mcp_tool", op.id(),
                    Map.of("clear", true, "why", "写操作「" + system.name() + " · " + op.name() + "」，参数明确"));
            if (d.confirmed()) {
                store.save(new CompanyMcpConfirmation(UUID.randomUUID().toString(), system.id(), op.id(), op.key(),
                        op.risk(), scopeKey, argsHash, digest(args), requester, grant.agentId(), grant.sessionId(),
                        grant.messageId(), grant.taskId(), runKind(grant), CompanyMcpConfirmation.Status.CONFIRMED,
                        CompanyMcpConfirmation.CONFIRMED_BY_SUPERAGENT, now, now, now.plusSeconds(trustSeconds)));
                return Outcome.yes(CompanyMcpConfirmation.CONFIRMED_BY_SUPERAGENT);
            }
        }
        CompanyMcpConfirmation pending = new CompanyMcpConfirmation(UUID.randomUUID().toString(), system.id(),
                op.id(), op.key(), op.risk(), scopeKey, argsHash, digest(args), requester, grant.agentId(),
                grant.sessionId(), grant.messageId(), grant.taskId(), runKind(grant),
                CompanyMcpConfirmation.Status.PENDING, null, null, now, now.plusSeconds(waitSeconds));
        store.save(pending);
        return await(pending);
    }

    private Outcome await(CompanyMcpConfirmation pending) {
        Instant deadline = pending.expiresAt();
        while (true) {
            Optional<CompanyMcpConfirmation> cur = store.find(pending.id());
            if (cur.isPresent()) {
                CompanyMcpConfirmation c = cur.get();
                if (c.status() == CompanyMcpConfirmation.Status.CONFIRMED) {
                    return Outcome.yes(c.decidedBy());
                }
                if (c.status() == CompanyMcpConfirmation.Status.CANCELLED) {
                    return Outcome.no("发起人取消了这次调用，未发出请求");
                }
                if (c.status() == CompanyMcpConfirmation.Status.EXPIRED) {
                    return Outcome.no("等待发起人确认超时，未发出请求");
                }
            }
            Instant now = Instant.now();
            if (!now.isBefore(deadline)) {
                store.decide(pending.id(), CompanyMcpConfirmation.Status.EXPIRED, null, now, deadline);
                Optional<CompanyMcpConfirmation> after = store.find(pending.id());
                if (after.isPresent() && after.get().status() == CompanyMcpConfirmation.Status.CONFIRMED) {
                    return Outcome.yes(after.get().decidedBy());
                }
                if (after.isPresent() && after.get().status() == CompanyMcpConfirmation.Status.CANCELLED) {
                    return Outcome.no("发起人取消了这次调用，未发出请求");
                }
                return Outcome.no("等待发起人确认超时，未发出请求");
            }
            try {
                Thread.sleep(Math.max(5, pollMillis));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Outcome.no("等待确认时被中断，未发出请求");
            }
        }
    }

    // --- the card in the UI ---

    /** Pending confirmations asked of {@code user} for an agent's chat (chat / super) or a task. */
    public List<CompanyMcpDtos.Confirmation> pending(String user, String agentId, String taskId) {
        if (user == null || user.isBlank()) {
            return List.of();
        }
        boolean byAgent = agentId != null && !agentId.isBlank();
        boolean byTask = taskId != null && !taskId.isBlank();
        if (!byAgent && !byTask) {
            return List.of();
        }
        return store.pending(user, byAgent ? agentId : null, byTask ? taskId : null, Instant.now(), 20).stream()
                .map(this::toDto).toList();
    }

    public CompanyMcpDtos.Confirmation confirm(String id, String user) {
        return decide(id, user, true);
    }

    public CompanyMcpDtos.Confirmation cancel(String id, String user) {
        return decide(id, user, false);
    }

    private CompanyMcpDtos.Confirmation decide(String id, String user, boolean confirm) {
        CompanyMcpConfirmation c = store.find(id).filter(x -> Objects.equals(x.requester(), user))
                .orElseThrow(() -> new NotFoundException("没有这条确认：" + id));
        if (c.status() != CompanyMcpConfirmation.Status.PENDING) {
            throw new ConflictException("这条确认已经处理过了");
        }
        Instant now = Instant.now();
        if (c.expired(now)) {
            store.decide(id, CompanyMcpConfirmation.Status.EXPIRED, null, now, c.expiresAt());
            throw new ConflictException("这条确认已经过期");
        }
        boolean moved = store.decide(id, confirm ? CompanyMcpConfirmation.Status.CONFIRMED
                        : CompanyMcpConfirmation.Status.CANCELLED, user, now,
                confirm ? now.plusSeconds(trustSeconds) : c.expiresAt());
        if (!moved) {
            throw new ConflictException("这条确认已经处理过了");
        }
        return toDto(store.find(id).orElse(c));
    }

    private CompanyMcpDtos.Confirmation toDto(CompanyMcpConfirmation c) {
        CompanyMcpSystem system = systems.find(c.systemId()).orElse(null);
        CompanyMcpOperation op = operations.find(c.operationId()).orElse(null);
        return new CompanyMcpDtos.Confirmation(c.id(), c.systemId(), system == null ? c.systemId() : system.name(),
                c.operationId(), c.tool(), op == null ? c.tool() : op.name(), op == null ? null : op.method(),
                op == null ? null : op.path(), c.risk(), c.paramsDigest(), c.requester(), c.agentId(), c.taskId(),
                c.status().name().toLowerCase(Locale.ROOT), c.createdAt(), c.expiresAt());
    }

    // --- keys ---

    /** One turn (chat reply), one task, one SuperAgent background round: what "the same call" means for reuse. */
    static String scopeKey(McpGrants.Grant grant) {
        if (grant.kind() == McpGrants.Kind.TASK && grant.taskId() != null) {
            return "task:" + grant.taskId();
        }
        if (grant.sessionId() != null && grant.messageId() != null) {
            return "turn:" + grant.sessionId() + ":" + grant.messageId();
        }
        if (grant.sessionId() != null) {
            return "session:" + grant.sessionId();
        }
        return "agent:" + (grant.agentId() == null ? "" : grant.agentId());
    }

    /** Tasks and background rounds: a write may be confirmed by the "confirm for me" rule; chat turns never are. */
    static boolean background(McpGrants.Grant grant) {
        return grant.kind() == McpGrants.Kind.TASK
                || (grant.kind() == McpGrants.Kind.SUPER && grant.sessionId() == null);
    }

    private static String runKind(McpGrants.Grant grant) {
        return grant.kind().name().toLowerCase(Locale.ROOT);
    }

    static String argsHash(JsonNode args) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(canonical(args).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    /** Deterministic JSON: object fields sorted by name, so equal arguments hash the same whatever key order came in. */
    private static String canonical(JsonNode n) {
        StringBuilder sb = new StringBuilder();
        writeCanonical(n, sb);
        return sb.toString();
    }

    private static void writeCanonical(JsonNode n, StringBuilder sb) {
        if (n == null || n.isNull() || n.isMissingNode()) {
            sb.append("null");
        } else if (n.isObject()) {
            List<String> names = new ArrayList<>();
            n.fieldNames().forEachRemaining(names::add);
            Collections.sort(names);
            sb.append('{');
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                try {
                    sb.append(JSON.writeValueAsString(names.get(i)));
                } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                    throw new IllegalStateException(e);
                }
                sb.append(':');
                writeCanonical(n.get(names.get(i)), sb);
            }
            sb.append('}');
        } else if (n.isArray()) {
            sb.append('[');
            for (int i = 0; i < n.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                writeCanonical(n.get(i), sb);
            }
            sb.append(']');
        } else {
            sb.append(n.toString());
        }
    }

    private static String digest(JsonNode args) {
        return CompanyMcpInvoker.digest(args);
    }
}
