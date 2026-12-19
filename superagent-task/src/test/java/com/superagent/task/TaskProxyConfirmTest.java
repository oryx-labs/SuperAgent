package com.superagent.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.api.task.TaskDto;
import com.superagent.core.chat.AgentEventSink;
import com.superagent.core.chat.AgentRunRequest;
import com.superagent.core.chat.AgentRunner;
import com.superagent.core.chat.AgentType;
import com.superagent.core.chat.Cancellation;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.proxyconfirm.ConfirmType;
import com.superagent.core.proxyconfirm.ProxyConfirmGate;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskPhaseStore;
import com.superagent.core.task.TaskStore;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.runtime.mcp.McpToolException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * A param table checked before its task exists must point at the task that gets created: the gate is asked about a
 * reserved task id, and create_task uses that id, so the to-do item settles when the task does.
 */
class TaskProxyConfirmTest {

    @org.junit.jupiter.api.BeforeEach
    void inCompany() {
        com.superagent.core.tenant.TenantContext.set("acme-" + UUID.randomUUID());
    }

    @org.junit.jupiter.api.AfterEach
    void leaveCompany() {
        com.superagent.core.tenant.TenantContext.clear();
    }

    private static final class InMemoryTaskStore implements TaskStore {
        private final Map<String, Task> rows = new LinkedHashMap<>();
        @Override public synchronized List<Task> listTasks() { return new ArrayList<>(rows.values()); }
        @Override public synchronized Optional<Task> findTask(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public synchronized Task save(Task t) { rows.put(t.id(), t); return t; }
        @Override public synchronized void delete(String id) { rows.remove(id); }
    }

    private static final class InMemoryRunStateStore implements com.superagent.core.task.TaskRunStateStore {
        private final Map<String, com.superagent.core.task.TaskRunState> rows = new LinkedHashMap<>();
        @Override public Optional<com.superagent.core.task.TaskRunState> find(String taskId) {
            return Optional.ofNullable(rows.get(taskId));
        }
        @Override public com.superagent.core.task.TaskRunState save(com.superagent.core.task.TaskRunState state) {
            rows.put(state.taskId(), state);
            return state;
        }
        @Override public void delete(String taskId) { rows.remove(taskId); }
    }

    private static final class InMemoryPhaseStore implements TaskPhaseStore {
        private final Map<String, String> rows = new LinkedHashMap<>();
        @Override public Optional<String> findPhasesJson(String taskId) { return Optional.ofNullable(rows.get(taskId)); }
        @Override public void save(String taskId, String json) { rows.put(taskId, json); }
        @Override public void delete(String taskId) { rows.remove(taskId); }
    }

    /** The gate as the orchestrator implements it: a decision is about one objectId; a record claims only that id. */
    private static final class RecordingGate implements ProxyConfirmGate {
        String objectId;
        Decision decision = Decision.refer("参数表里还有 1 项待你确认（❓）");
        private final Map<String, ConfirmType> records = new LinkedHashMap<>();
        private final Map<String, String> recordObjects = new LinkedHashMap<>();

        @Override public Decision decide(String owner, String projectId, ConfirmType type, String objectType,
                                         String objectId, Map<String, Object> facts) {
            this.objectId = objectId;
            if (decision.confirmed()) {
                records.put(decision.recordId(), type);
                recordObjects.put(decision.recordId(), objectId);
            }
            return decision;
        }

        @Override public Optional<ConfirmType> claimable(String owner, String recordId, String objectId) {
            return objectId != null && objectId.equals(recordObjects.get(recordId))
                    ? Optional.ofNullable(records.get(recordId)) : Optional.empty();
        }

        @Override public void attach(String owner, String recordId, String objectId) {
            if (records.containsKey(recordId)) {
                recordObjects.put(recordId, objectId);
            }
        }
    }

    private final RecordingGate gate = new RecordingGate();
    private final InMemoryTaskStore store = new InMemoryTaskStore();
    private final TaskMcpTools tools;

    TaskProxyConfirmTest() {
        AgentRunner runner = new AgentRunner() {
            @Override public AgentType type() { return AgentType.CLAUDE; }
            @Override public void run(AgentRunRequest req, AgentEventSink sink, Cancellation c) { }
        };
        TaskService service = new TaskService(store, new InMemoryPhaseStore(), new InMemoryRunStateStore(),
                mock(ChatStore.class), List.of(runner), null,
                System.getProperty("java.io.tmpdir") + "/sa-test-" + UUID.randomUUID(),
                "", "", false, 1, "ada", null, null, null, null, null);
        service.setProxyConfirmGate(gate);
        tools = new TaskMcpTools(service);
    }

    private static final McpGrants.Grant GRANT =
            new McpGrants.Grant("t", McpGrants.Kind.CHAT, "ada", null, "agent1", "s1", "m1", null);

    private String call(String tool, ObjectNode args) {
        return tools.call(GRANT, tool, args).text();
    }

    private static ObjectNode args() {
        return new ObjectMapper().createObjectNode();
    }

    private String createTask(String taskId, String proxyConfirmId) {
        ObjectNode a = args().put("title", "写周报").put("brief", "汇总本周工作").put("kind", "general");
        if (taskId != null) {
            a.put("task_id", taskId);
        }
        if (proxyConfirmId != null) {
            a.put("proxy_confirm_id", proxyConfirmId);
        }
        return call("create_task", a);
    }

    @Test
    void theReferedParamTablePointsAtTheTaskThatGetsCreated() {
        String answer = call("proxy_confirm_params", args().put("title", "写周报").put("open_params", 1));
        assertThat(gate.objectId).isNotEqualTo("写周报");
        assertThatCode(() -> UUID.fromString(gate.objectId)).doesNotThrowAnyException();
        assertThat(answer).contains(gate.objectId);

        createTask(gate.objectId, null);
        assertThat(store.findTask(gate.objectId)).isPresent();
    }

    @Test
    void aProxyConfirmedTableCarriesItsReservedTaskId() {
        gate.decision = new ProxyConfirmGate.Decision(true, "参数表里没有待确认项", "rec1");
        String answer = call("proxy_confirm_params", args().put("title", "写周报").put("open_params", 0));
        assertThat(answer).contains("proxy_confirm_id=rec1").contains("task_id=" + gate.objectId);

        createTask(gate.objectId, "rec1");
        assertThat(store.findTask(gate.objectId)).isPresent();
    }

    @Test
    void aProxyConfirmationWithoutItsReservedTaskIdIsRefused() {
        gate.decision = new ProxyConfirmGate.Decision(true, "参数表里没有待确认项", "rec1");
        call("proxy_confirm_params", args().put("title", "写周报").put("open_params", 0));
        assertThatThrownBy(() -> createTask(null, "rec1")).isInstanceOf(McpToolException.class);
        assertThat(store.listTasks()).isEmpty();
    }

    @Test
    void aMadeUpTaskIdIsRefused() {
        assertThatThrownBy(() -> createTask("not-a-uuid", null)).isInstanceOf(McpToolException.class);
        assertThat(store.listTasks()).isEmpty();
    }
}