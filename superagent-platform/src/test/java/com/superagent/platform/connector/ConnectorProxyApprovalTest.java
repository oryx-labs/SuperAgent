package com.superagent.platform.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.connector.ConnectorAuthMethod;
import com.superagent.core.connector.ConnectorTransport;
import com.superagent.core.connector.McpServerSpec;
import com.superagent.core.permission.Decision;
import com.superagent.core.permission.Obligation;
import com.superagent.core.security.ProtectedOperation;
import com.superagent.core.security.ProtectedOperationStore;
import com.superagent.platform.security.ProtectedOperations;
import com.superagent.runtime.mcp.McpClient;
import com.superagent.runtime.mcp.McpToolDeniedException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** M4 + §5.4: require_confirm holds a connector write as PENDING_APPROVAL until a person confirms it. */
class ConnectorProxyApprovalTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Minimal in-memory protected-operation store (same conditional semantics as the JDBC one). */
    static final class Store implements ProtectedOperationStore {
        final Map<String, ProtectedOperation> rows = new java.util.LinkedHashMap<>();

        @Override public void insert(ProtectedOperation op) { rows.put(op.id(), op); }
        @Override public Optional<ProtectedOperation> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<ProtectedOperation> findByKey(String key) {
            return rows.values().stream().filter(r -> r.operationKey().equals(key)).reduce((a, b) -> b);
        }
        @Override public boolean transition(String id, Set<String> from, String to, String approval,
                                            String externalId, String result, Instant now) {
            ProtectedOperation r = rows.get(id);
            if (r == null || !from.contains(r.status())) {
                return false;
            }
            rows.put(id, new ProtectedOperation(r.id(), r.operationKey(), r.taskId(), r.step(), r.userId(),
                    r.credential(), r.tool(), r.target(), r.paramsJson(), r.contentVersion(), to,
                    approval != null ? approval : r.approval(), externalId != null ? externalId : r.externalId(),
                    result != null ? result : r.result(), r.createdAt(), now));
            return true;
        }
        @Override public List<ProtectedOperation> expire(String cutoff, Instant now) { return List.of(); }
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ProtectedOperationStore> provider(ProtectedOperationStore store) {
        ObjectProvider<ProtectedOperationStore> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(store);
        return p;
    }

    @Test
    void aWriteNeedingConfirmationWaitsForApprovalAndThenRunsOnce() throws Exception {
        ConnectorService connectors = mock(ConnectorService.class);
        McpServerSpec spec = new McpServerSpec("gitlab", ConnectorTransport.HTTP, "https://gitlab.example.com/mcp",
                Map.of(), null, List.of(), Map.of());
        when(connectors.specFor("gitlab", "alice")).thenReturn(Optional.of(spec));
        when(connectors.authMethod("gitlab")).thenReturn(Optional.of(ConnectorAuthMethod.PERSONAL_TOKEN));
        when(connectors.usesSharedCredential("gitlab", "alice")).thenReturn(false);
        McpClient mcp = mock(McpClient.class);
        ObjectNode def = JSON.createObjectNode();
        def.put("name", "create_issue");
        def.putObject("annotations").put("readOnlyHint", false);
        when(mcp.listTools(eq(spec), any())).thenReturn(List.of(def));
        when(mcp.callTool(eq(spec), eq("create_issue"), any(), any()))
                .thenReturn(new McpClient.ToolCallResult(null, "created #1"));
        ConnectorToolPermissions permissions = mock(ConnectorToolPermissions.class);
        when(permissions.decide("alice", "ag1", "gitlab", "create_issue", "write"))
                .thenReturn(Decision.allow(Decision.SOURCE_BUILTIN, "ok", null)
                        .withObligations(List.of(Obligation.requireConfirm())));
        Store store = new Store();
        ProtectedOperations ops = new ProtectedOperations(provider(store));
        ConnectorProxy proxy = new ConnectorProxy(connectors, mcp);
        proxy.setPermissions(permissions);
        proxy.setProtectedOps(ops);
        JsonNode args = JSON.readTree("{\"title\":\"bug\",\"token\":\"secret-value\"}");

        assertThatThrownBy(() -> proxy.call("gitlab", "alice", "ag1", "create_issue", args))
                .isInstanceOf(McpToolDeniedException.class).hasMessageContaining("需要有人确认");
        verify(mcp, never()).callTool(any(), any(), any(), any());
        ProtectedOperation pending = store.rows.values().iterator().next();
        assertThat(pending.status()).isEqualTo(ProtectedOperation.PENDING_APPROVAL);
        assertThat(pending.paramsJson()).contains("\"token\":\"***\"").doesNotContain("secret-value");

        assertThat(ops.approve(pending.id(), "alice")).isTrue();
        McpClient.ToolCallResult ok = proxy.call("gitlab", "alice", "ag1", "create_issue", args);
        assertThat(ok.text()).isEqualTo("created #1");
        verify(mcp, times(1)).callTool(eq(spec), eq("create_issue"), any(), any());
        assertThat(store.rows.get(pending.id()).status()).isEqualTo(ProtectedOperation.SUCCEEDED);

        assertThatThrownBy(() -> proxy.call("gitlab", "alice", "ag1", "create_issue", args))
                .isInstanceOf(McpToolDeniedException.class).hasMessageContaining("已经执行过");
        verify(mcp, times(1)).callTool(eq(spec), eq("create_issue"), any(), any());
    }
}
