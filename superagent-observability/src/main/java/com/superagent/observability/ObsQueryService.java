package com.superagent.observability;

import com.superagent.api.observability.ObsCostRowDto;
import com.superagent.api.observability.ObsExperimentRowDto;
import com.superagent.api.observability.ObsModelCallDto;
import com.superagent.api.observability.ObsModelRowDto;
import com.superagent.api.observability.ObsQualityRowDto;
import com.superagent.api.observability.ObsSpanDto;
import com.superagent.api.observability.ObsSummaryDto;
import com.superagent.api.observability.ObsTraceDto;
import com.superagent.api.observability.QualitySignalDto;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.ObsStatsStore;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.observability.QualitySignal;
import com.superagent.core.observability.QualityType;
import com.superagent.core.task.TaskStore;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Queries behind the pages. Detail is read for one trace; overviews aggregate a bounded range in memory. */
@Service
public class ObsQueryService {

    private static final int MAX_DAYS = 90;

    private final ObservabilityStore store;
    private final TaskStore tasks;

    private final ObsStatsStore stats;
    private ObsRecorder recorder; // null in tests: no dropped-write count
    private com.superagent.core.observability.ObsExperimentStore experiments; // null in tests

    public ObsQueryService(ObservabilityStore store, TaskStore tasks, ObsStatsStore stats) {
        this.store = store;
        this.tasks = tasks;
        this.stats = stats;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRecorder(ObsRecorder recorder) {
        this.recorder = recorder;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setExperiments(com.superagent.core.observability.ObsExperimentStore experiments) {
        this.experiments = experiments;
    }

    private ObsSettingsService settings; // null in tests: everything comes from detail
    private com.superagent.core.agent.AgentStore agents; // null in tests: a chat trace is its sender's only
    private com.superagent.core.agent.AgentMemberStore members;
    private com.superagent.core.project.ProjectAccess projects;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAgentAccess(com.superagent.core.agent.AgentStore agents, com.superagent.core.agent.AgentMemberStore members) {
        this.agents = agents;
        this.members = members;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProjects(com.superagent.core.project.ProjectAccess projects) {
        this.projects = projects;
    }

    /** Who may open a chat with this agent sees its replies' traces too: the owner, a collaborator, a project mate. */
    private boolean opensAgent(String agentId, String user) {
        if (agents == null || agentId == null || agentId.isBlank()) {
            return false;
        }
        return agents.find(agentId)
                .filter(a -> a.status() != com.superagent.core.agent.AgentStatus.DELETED)
                .filter(a -> user.equals(a.owner())
                        || (members != null && members.members(a.id()).stream().anyMatch(m -> m.username().equals(user)))
                        || (projects != null && projects.sharesProject(a.id(), user)))
                .isPresent();
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSettings(ObsSettingsService settings) {
        this.settings = settings;
    }

    /** One task's X-ray; a member sees only their own task. */
    public ObsTraceDto trace(String taskId, String viewer, boolean admin) {
        String traceId = "task:" + taskId;
        ObsTrace trace = store.findTrace(traceId)
                .orElseThrow(() -> new NotFoundException("No trace for task " + taskId));
        if (!admin && !viewer.equals(trace.userId())) {
            boolean owner = tasks.findTask(taskId).map(t -> viewer.equals(t.createdBy())).orElse(false);
            if (!owner) {
                throw new NotFoundException("No trace for task " + taskId); // don't reveal that it exists
            }
        }
        return dto(trace, true);
    }

    /**
     * Any trace by its id: a task's goes through the task's own check; a chat reply's is for whoever may open that
     * chat (the agent's owner, collaborators, project mates), as well as its sender and admins; anything else is its
     * sender's or an admin's. Someone else gets "not found", not "forbidden".
     */
    public ObsTraceDto traceById(String traceId, String viewer, boolean admin) {
        if (traceId != null && traceId.startsWith("task:")) {
            return trace(traceId.substring("task:".length()), viewer, admin);
        }
        ObsTrace trace = store.findTrace(traceId == null ? "" : traceId)
                .filter(t -> admin || viewer.equals(t.userId()) || ("CHAT".equals(t.kind()) && opensAgent(t.agentId(), viewer)))
                .orElseThrow(() -> new NotFoundException("No trace " + traceId));
        return dto(trace, true);
    }

    /**
     * The company's (or one person's) runs in a range, aggregated in the database. Where the range reaches past the
     * detail's retention, the company-wide numbers carry on from the daily rollups ({@code fromRollups}); the p95 is
     * the detail's only, as percentiles of separate days can't be combined.
     */
    public ObsSummaryDto summary(Instant from, Instant to, String userId) {
        Window w = window(from, to);
        String user = blank(userId);
        ObsStatsStore.TraceTotals t = stats.traces(w.from, w.to, user);
        ObsStatsStore.CallTotals c = stats.calls(w.from, w.to, user);
        int traces = t.traces();
        int done = t.done();
        int failed = t.failed();
        double cost = c.costUsd();
        long tokensIn = c.tokensIn();
        long tokensOut = c.tokensOut();
        boolean fromRollups = false;
        if (settings != null && user == null) {
            Instant cutoff = Instant.now().minus(Duration.ofDays(settings.current().detailRetentionDays()))
                    .truncatedTo(java.time.temporal.ChronoUnit.DAYS);
            if (w.from.isBefore(cutoff)) {
                Instant last = cutoff.minusMillis(1);
                for (var r : store.costRollups("DAY", w.from, last, 20_000)) {
                    cost += r.costUsd();
                    tokensIn += r.tokensIn();
                    tokensOut += r.tokensOut();
                    fromRollups = true;
                }
                for (var r : store.latencyRollups("DAY", w.from, last, 1_000)) {
                    if ("trace".equals(r.segment())) {
                        traces += r.count();
                        fromRollups = true;
                    }
                }
                for (var r : store.qualityRollups("DAY", w.from, last, 20_000)) {
                    if ("SUCCESS".equals(r.type())) {
                        done += (int) Math.round(r.sum());
                        failed += r.count() - (int) Math.round(r.sum());
                    }
                }
            }
        }
        double successRate = done + failed == 0 ? 0 : (double) done / (done + failed);
        long dropped = recorder == null ? 0 : recorder.droppedForCompany(TenantContext.current().orElse(null));
        return new ObsSummaryDto(w.from, w.to, traces, done, failed, t.running(), successRate, cost, tokensIn,
                tokensOut, t.p95Ms(), fromRollups, dropped);
    }

    public List<ObsModelRowDto> models(Instant from, Instant to) {
        Window w = window(from, to);
        return stats.models(w.from, w.to).stream().map(r -> new ObsModelRowDto(r.model(), r.provider(), r.calls(),
                r.costUsd(), r.tokensIn(), r.tokensOut(), r.tokensCacheRead(), r.tokensCacheWrite(),
                r.calls() == 0 ? 0 : (double) r.errors() / r.calls(), r.avgMs(), r.p95Ms())).toList();
    }

    public List<ObsQualityRowDto> quality(Instant from, Instant to) {
        Window w = window(from, to);
        return stats.quality(w.from, w.to, false).stream()
                .map(r -> new ObsQualityRowDto(r.type().toLowerCase(java.util.Locale.ROOT), r.count(), r.sum())).toList();
    }

    /** Cost by model (a model on several providers is one row). */
    public List<ObsCostRowDto> costs(Instant from, Instant to) {
        Window w = window(from, to);
        Map<String, double[]> byModel = new LinkedHashMap<>();
        for (var r : stats.models(w.from, w.to)) {
            double[] v = byModel.computeIfAbsent(r.model() == null ? "" : r.model(), k -> new double[3]);
            v[0] += r.calls();
            v[1] += r.costUsd();
            v[2] += r.tokensIn() + r.tokensOut();
        }
        List<ObsCostRowDto> rows = new ArrayList<>();
        byModel.forEach((model, v) -> rows.add(new ObsCostRowDto(model, (int) v[0], v[1], (long) v[2])));
        rows.sort(Comparator.comparingDouble(ObsCostRowDto::costUsd).reversed());
        return rows;
    }

    /** Each experiment variant's tasks: how many ran, how they ended, what they cost and how long they took. */
    public List<ObsExperimentRowDto> experiments(Instant from, Instant to) {
        if (experiments == null) {
            return List.of();
        }
        Window w = window(from, to);
        return experiments.variants(w.from, w.to).stream().map(r -> new ObsExperimentRowDto(r.key(), r.variant(),
                r.model(), r.runs(), r.done(), r.failed(), r.costUsd(),
                r.done() + r.failed() == 0 ? 0 : (double) r.failed() / (r.done() + r.failed()), r.p95Ms())).toList();
    }

    /** Trace search; rows carry no timeline (open one for that). */
    public List<ObsTraceDto> search(Instant from, Instant to, String userId, ObsStatus status, int limit) {
        return search(from, to, userId, status, null, limit);
    }

    /** As above, narrowed to runs that carried the given isolation level ({@code worker.isolation}); null matches all. */
    public List<ObsTraceDto> search(Instant from, Instant to, String userId, ObsStatus status, String isolation,
                                    int limit) {
        Window w = window(from, to);
        return store.traces(w.from, w.to, blank(userId), status, blank(isolation), Math.min(500, Math.max(1, limit)))
                .stream().map(t -> dto(t, false)).toList();
    }

    private ObsTraceDto dto(ObsTrace trace, boolean details) {
        long duration = trace.endedAt() == null ? Duration.between(trace.startedAt(), Instant.now()).toMillis()
                : Duration.between(trace.startedAt(), trace.endedAt()).toMillis();
        List<ObsSpanDto> spans = details ? store.spans(trace.id()).stream().map(ObsQueryService::span).toList()
                : List.of();
        List<ObsModelCallDto> calls = details
                ? store.modelCalls(trace.id()).stream().map(ObsQueryService::call).toList() : List.of();
        List<QualitySignalDto> quality = details
                ? store.qualitySignals(trace.id()).stream().map(ObsQueryService::quality).toList() : List.of();
        return new ObsTraceDto(trace.id(), trace.kind(), trace.subjectId(), trace.userId(), trace.agentId(),
                trace.projectId(), trace.startedAt(), trace.endedAt(), duration, trace.status().name().toLowerCase(),
                trace.summary(), spans, calls, quality);
    }

    private static ObsSpanDto span(ObsSpan s) {
        long duration = s.endedAt() == null ? 0 : Duration.between(s.startedAt(), s.endedAt()).toMillis();
        return new ObsSpanDto(s.id(), s.parentSpanId(), s.kind().name().toLowerCase(), s.name(), s.step(), s.attempt(),
                s.startedAt(), s.endedAt(), duration, s.status().name().toLowerCase(), s.errorCode(), s.model(),
                s.provider(), s.tokensIn(), s.tokensOut(), s.tokensCacheRead(), s.tokensCacheWrite(), s.costUsd(),
                s.attributes(), s.sampleRate());
    }

    private static ObsModelCallDto call(ObsModelCall c) {
        return new ObsModelCallDto(c.id(), c.spanId(), c.model(), c.provider(), c.priceSnapshot(), c.tokensIn(),
                c.tokensOut(), c.tokensCacheRead(), c.tokensCacheWrite(), c.costUsd(), c.ttftMs(), c.totalMs(),
                c.status().name().toLowerCase(), c.errorCode(), c.createdAt());
    }

    private static QualitySignalDto quality(QualitySignal q) {
        return new QualitySignalDto(q.id(), q.type().name().toLowerCase(), q.value(), q.source(), q.confidence(),
                q.createdAt());
    }

    private Window window(Instant from, Instant to) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(Duration.ofDays(7)) : from;
        if (start.isAfter(end)) {
            throw new IllegalArgumentException("from must be before to");
        }
        if (Duration.between(start, end).toDays() > MAX_DAYS) {
            start = end.minus(Duration.ofDays(MAX_DAYS));
        }
        return new Window(start, end);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    static long p95(List<Long> values) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Long> sorted = new ArrayList<>(values);
        sorted.sort(Long::compareTo);
        int index = (int) Math.ceil(sorted.size() * 0.95) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }

    private record Window(Instant from, Instant to) {
    }
}
