package com.superagent.observability;

import com.superagent.core.notice.NoticeEvents;
import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.observability.QualitySignal;
import com.superagent.core.observability.QualityType;
import com.superagent.core.observability.SpanHandle;
import com.superagent.core.observability.SpanRecorder;
import com.superagent.core.observability.TraceHandle;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Turns the task status events every module already publishes into one trace per task: queue, schedule, the time a
 * person was deciding, delivery, and the quality signal at the end. No task code depends on observability.
 */
@Component
public class ObsTaskListener {

    private static final Logger log = LoggerFactory.getLogger(ObsTaskListener.class);

    private final TaskStore tasks;
    private final ObservabilityStore store;
    private final SpanRecorder recorder;

    private final Map<String, TraceHandle> open = new ConcurrentHashMap<>();
    private final Map<String, SpanHandle> waiting = new ConcurrentHashMap<>();
    private final Set<String> closed = ConcurrentHashMap.newKeySet();
    /** A task is announced as pending more than once (created, then admitted); its queue time is one span. */
    private final Set<String> queued = ConcurrentHashMap.newKeySet();

    private com.superagent.core.task.TaskModelChoiceStore choices; // null in tests: no routing label
    private com.superagent.core.task.TaskAgentStore taskAgents; // null in tests
    private com.superagent.core.project.ProjectAccess projects; // null in tests

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setChoices(com.superagent.core.task.TaskModelChoiceStore choices) {
        this.choices = choices;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTaskAgents(com.superagent.core.task.TaskAgentStore taskAgents) {
        this.taskAgents = taskAgents;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProjects(com.superagent.core.project.ProjectAccess projects) {
        this.projects = projects;
    }

    private String lookup(java.util.function.Supplier<java.util.Optional<String>> find) {
        try {
            return find.get().orElse(null);
        } catch (RuntimeException e) {
            return null; // a missing link only costs the drill-down a key
        }
    }

    public ObsTaskListener(TaskStore tasks, ObservabilityStore store, SpanRecorder recorder) {
        this.tasks = tasks;
        this.store = store;
        this.recorder = recorder;
    }

    @EventListener
    public void onTask(NoticeEvents.TaskStatusChanged e) {
        try {
            handle(e);
        } catch (RuntimeException ex) {
            log.warn("observability could not record task {}: {}", e.taskId(), ex.getMessage(), ex);
        }
    }

    private void handle(NoticeEvents.TaskStatusChanged e) {
        String traceId = "task:" + e.taskId();
        if (closed.contains(traceId)) {
            return;
        }
        Task task = tasks.findTask(e.taskId()).orElse(null);
        ensureTrace(traceId, e, task);
        switch (e.status()) {
            case "pending" -> queue(traceId, e, task);
            case "running" -> {
                finishWait(traceId, e);
                schedule(traceId, e, task);
            }
            case "needs_confirmation" -> beginWait(traceId, e, task);
            case "done" -> {
                finishWait(traceId, e);
                deliver(traceId, e);
                quality(traceId, e, QualityType.SUCCESS, 1);
                close(traceId, ObsStatus.OK, e, task);
            }
            case "error" -> {
                finishWait(traceId, e);
                quality(traceId, e, QualityType.SUCCESS, 0);
                quality(traceId, e, QualityType.REWORK, e.retrying() ? 1 : 0);
                close(traceId, ObsStatus.ERROR, e, task);
            }
            case "stopped", "deleted" -> {
                finishWait(traceId, e);
                close(traceId, ObsStatus.CANCELLED, e, task);
            }
            default -> {
                // waiting: a complex task whose subtasks are running; no new timeline entry
            }
        }
    }

    private void ensureTrace(String traceId, NoticeEvents.TaskStatusChanged e, Task task) {
        if (open.containsKey(traceId)) {
            return;
        }
        Instant started = store.findTrace(traceId).map(ObsTrace::startedAt)
                .orElseGet(() -> task != null && task.createdAt() != null ? task.createdAt() : Instant.now());
        String agent = taskAgents == null ? null : lookup(() -> taskAgents.agentOf(e.taskId()));
        String project = projects == null ? null : lookup(() -> projects.projectOfTask(e.taskId()));
        Map<String, Object> summary = new java.util.LinkedHashMap<>();
        summary.put("title", e.title());
        summary.put("source", e.source());
        if (task != null && task.flow() != null) {
            summary.put("flow", task.flow());
        }
        if (task != null && task.model() != null) {
            summary.put("model", task.model());
        }
        TraceHandle handle = recorder.startTrace(new ObsTrace(traceId, "TASK", e.taskId(),
                task != null ? task.createdBy() : e.owner(), agent, project, started, null, ObsStatus.RUNNING,
                summary));
        open.put(traceId, handle);
    }

    private void queue(String traceId, NoticeEvents.TaskStatusChanged e, Task task) {
        if (!queued.add(traceId)) {
            return;
        }
        Instant started = task != null && task.createdAt() != null ? task.createdAt() : Instant.now();
        SpanHandle span = recorder.startSpan(span(traceId, null, ObsKind.QUEUE, "queue", e, 1, started));
        span.end(ObsStatus.OK);
    }

    private void schedule(String traceId, NoticeEvents.TaskStatusChanged e, Task task) {
        Map<String, Object> attributes = new java.util.LinkedHashMap<>();
        attributes.put("status", e.status());
        if (task != null && task.model() != null) {
            attributes.put("model", task.model());
        }
        if (task != null && task.tier() != null) {
            attributes.put("tier", task.tier());
        }
        SpanHandle span = recorder.startSpan(new ObsSpan(UUID.randomUUID().toString(), traceId, null, ObsKind.SCHEDULE,
                "schedule", null, 1, Instant.now(), null, ObsStatus.RUNNING, null, null, null, null, null, null, null,
                null, attributes, 1));
        span.end(ObsStatus.OK);
    }

    private void beginWait(String traceId, NoticeEvents.TaskStatusChanged e, Task task) {
        SpanHandle span = recorder.startSpan(span(traceId, null, ObsKind.HUMAN_WAIT, "waiting for a person", e, 1,
                Instant.now()));
        waiting.put(e.taskId(), span);
    }

    private void finishWait(String traceId, NoticeEvents.TaskStatusChanged e) {
        SpanHandle span = waiting.remove(e.taskId());
        if (span != null) {
            span.end(ObsStatus.OK);
            quality(traceId, e, QualityType.HUMAN_INTERVENTION, 1);
        }
    }

    private void deliver(String traceId, NoticeEvents.TaskStatusChanged e) {
        SpanHandle span = recorder.startSpan(span(traceId, null, ObsKind.DELIVER, "deliver", e, 1, Instant.now()));
        span.end(ObsStatus.OK);
    }

    private void quality(String traceId, NoticeEvents.TaskStatusChanged e, QualityType type, double value) {
        recorder.quality(new QualitySignal(UUID.randomUUID().toString(), traceId, e.taskId(), type, value, "SYSTEM",
                1.0, Instant.now()));
    }

    private void close(String traceId, ObsStatus status, NoticeEvents.TaskStatusChanged e, Task task) {
        TraceHandle handle = open.remove(traceId);
        closed.add(traceId);
        queued.remove(traceId);
        Map<String, Object> summary = new java.util.LinkedHashMap<>();
        summary.put("title", e.title());
        summary.put("source", e.source());
        summary.put("status", status.name().toLowerCase());
        if (task != null && task.flow() != null) {
            summary.put("flow", task.flow());
        }
        if (task != null && task.model() != null) {
            summary.put("model", task.model());
        }
        String routing = routingBy(e.taskId());
        if (routing != null) {
            summary.put("routing", routing);
        }
        if (task != null && task.spend() != null) {
            summary.put("costUsd", task.spend().doubleValue());
        }
        if (e.error() != null && !e.error().isBlank()) {
            summary.put("error", e.error());
        }
        if (handle != null) {
            handle.end(status, summary);
        }
    }

    /** Who picked the model it ran on: the last decision that was not a reviewer's (a reviewer does not run it). */
    private String routingBy(String taskId) {
        if (choices == null) {
            return null;
        }
        try {
            return choices.list(taskId).stream()
                    .filter(c -> !com.superagent.core.task.TaskModelChoice.BY_REVIEWER.equals(c.by()))
                    .reduce((a, b) -> b).map(com.superagent.core.task.TaskModelChoice::by).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static ObsSpan span(String traceId, String parent, ObsKind kind, String name,
                                NoticeEvents.TaskStatusChanged e, int attempt, Instant started) {
        return new ObsSpan(UUID.randomUUID().toString(), traceId, parent, kind, name, null, attempt, started, null,
                ObsStatus.RUNNING, null, null, null, null, null, null, null, null,
                Map.of("status", e.status(), "source", e.source()), 1);
    }
}
