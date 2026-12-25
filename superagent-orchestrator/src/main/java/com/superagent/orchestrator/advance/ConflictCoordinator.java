package com.superagent.orchestrator.advance;

import com.superagent.core.advancement.AdvanceAction;
import com.superagent.core.advancement.AdvancementRun;
import com.superagent.core.advancement.AdvancementStore;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectItemKind;
import com.superagent.core.project.ProjectItemStore;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.proxyconfirm.ConfirmType;
import com.superagent.core.proxyconfirm.ProxyConfirmGate;
import com.superagent.core.task.AssigneeType;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskDependency;
import com.superagent.core.task.TaskDependencyStore;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.task.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * The project SuperAgent's conflict coordination: tasks of one project that share a repository and don't wait for
 * one another can run (or merge) in parallel and clash. The coordinator puts them in one order: consistent with the
 * waits they already have, earlier/started first, then by creation — and lets each unstarted task wait for the one
 * before it. Changing the plan is the owner's call, so it acts only by their "代我确认" rule (task parameters), and
 * otherwise nudges the owner once a day. Tasks already started can't be reordered: the owner is told about those
 * too. One repository per project per pass, at most three waits per pass.
 */
@Component
public class ConflictCoordinator {

    private static final Logger log = LoggerFactory.getLogger(ConflictCoordinator.class);

    static final Duration SCAN_EVERY = Duration.ofMinutes(1);
    static final int MAX_PER_PASS = 3;
    static final int MAX_PER_PROJECT = 3;
    private static final int LISTED = 3;

    private final ProjectStore projects;
    private final ProjectItemStore items;
    private final TaskStore tasks;
    private final TaskService taskService;
    private final TaskDependencyStore dependencies;
    private final ProxyConfirmGate rules;
    private final AdvancementStore runs;
    private final NoticeStore notices;
    private final Map<String, Instant> lastScan = new ConcurrentHashMap<>();

    public ConflictCoordinator(ProjectStore projects, ProjectItemStore items, TaskStore tasks, TaskService taskService,
                               TaskDependencyStore dependencies, ProxyConfirmGate rules, AdvancementStore runs,
                               NoticeStore notices) {
        this.projects = projects;
        this.items = items;
        this.tasks = tasks;
        this.taskService = taskService;
        this.dependencies = dependencies;
        this.rules = rules;
        this.runs = runs;
        this.notices = notices;
    }

    /** One pass over the current company's projects. */
    public void tick(Instant now) {
        String company = TenantContext.current().orElse("");
        Instant last = lastScan.get(company);
        if (last != null && last.plus(SCAN_EVERY).isAfter(now)) {
            return;
        }
        lastScan.put(company, now);
        Map<String, List<TaskDependency>> waits = byTask(dependencies.all());
        int added = 0;
        for (Project p : projects.list()) {
            if (added >= MAX_PER_PASS) {
                return;
            }
            if (p.archived() || p.owner() == null || p.owner().isBlank()) {
                continue;
            }
            added += plan(p, waits, now, Math.min(MAX_PER_PASS - added, MAX_PER_PROJECT));
        }
    }

    /** Orders the project's first conflicting repository; how many waits were added. */
    private int plan(Project p, Map<String, List<TaskDependency>> waits, Instant now, int budget) {
        List<Task> active = new ArrayList<>();
        for (String id : items.items(ProjectItemKind.TASK, p.id())) {
            Task t = tasks.findTask(id).orElse(null);
            if (t == null || t.status() == TaskStatus.DONE || t.status() == TaskStatus.STOPPED
                    || t.status() == TaskStatus.DELETED || t.assigneeType() != AssigneeType.AGENT) {
                continue;
            }
            if (t.repo() == null || t.repo().isBlank()) {
                continue;
            }
            active.add(t);
        }
        Map<String, List<Task>> groups = new TreeMap<>();
        for (Task t : active) {
            groups.computeIfAbsent(repoKey(t.repo()), k -> new ArrayList<>()).add(t);
        }
        for (Map.Entry<String, List<Task>> entry : groups.entrySet()) {
            List<Task> group = entry.getValue();
            if (group.size() < 2) {
                continue;
            }
            List<Task> order = orderOf(group, waits);
            if (order.isEmpty()) {
                continue; // a loop in what they wait for: nothing sensible to add
            }
            List<String[]> pairs = new ArrayList<>();
            List<Task> startedParallel = new ArrayList<>();
            for (int i = 1; i < order.size(); i++) {
                Task earlier = order.get(i - 1);
                Task later = order.get(i);
                if (waitsOn(later.id(), earlier.id(), waits)) {
                    continue;
                }
                if (!started(later)) {
                    pairs.add(new String[]{later.id(), earlier.id()});
                } else {
                    startedParallel.add(later);
                }
            }
            if (pairs.isEmpty()) {
                if (!startedParallel.isEmpty()) {
                    nudge(p, entry.getKey(), group, false, now);
                }
                continue;
            }
            ProxyConfirmGate.Decision decision = rules.decide(p.owner(), p.id(), ConfirmType.TASK_PARAMS,
                    "conflict", p.id() + ":" + entry.getKey(), Map.of("openParams", 0));
            if (!decision.confirmed()) {
                nudge(p, entry.getKey(), group, true, now);
                continue;
            }
            List<String> details = new ArrayList<>();
            for (String[] pair : pairs) {
                if (details.size() >= budget) {
                    break;
                }
                try {
                    taskService.waitFor(pair[0], pair[1], p.owner());
                    waits.computeIfAbsent(pair[0], k -> new ArrayList<>())
                            .add(new TaskDependency(pair[0], pair[1], now, null));
                    details.add(pair[0] + "->" + pair[1]);
                } catch (RuntimeException e) {
                    log.warn("ordering task {} after {} failed: {}", pair[0], pair[1], e.getMessage());
                }
            }
            if (details.isEmpty()) {
                nudge(p, entry.getKey(), group, false, now);
                continue;
            }
            runs.log(new AdvancementRun(UUID.randomUUID().toString(), WorkItemType.PROJECT, p.id(), p.owner(),
                    null, AdvanceAction.ORDER,
                    "为仓库「" + entry.getKey() + "」的并行任务排了先后：" + names(group),
                    String.join(",", details), now));
            return details.size();
        }
        return 0;
    }

    /** The tasks in dependency order (what waits comes after what it waits for), ties by started, then creation. */
    private static List<Task> orderOf(List<Task> group, Map<String, List<TaskDependency>> waits) {
        Map<String, Task> byId = new LinkedHashMap<>();
        group.forEach(t -> byId.put(t.id(), t));
        Map<String, Set<String>> next = new HashMap<>();
        Map<String, Integer> indegree = new HashMap<>();
        byId.keySet().forEach(id -> indegree.put(id, 0));
        for (Task t : group) {
            for (TaskDependency d : waits.getOrDefault(t.id(), List.of())) {
                if (!byId.containsKey(d.dependsOn()) || d.dependsOn().equals(t.id())) {
                    continue;
                }
                if (next.computeIfAbsent(d.dependsOn(), k -> new LinkedHashSet<>()).add(t.id())) {
                    indegree.merge(t.id(), 1, Integer::sum);
                }
            }
        }
        Comparator<Task> order = Comparator.comparingInt((Task t) -> started(t) ? 0 : 1)
                .thenComparing(Task::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Task::id);
        java.util.PriorityQueue<Task> ready = new java.util.PriorityQueue<>(order);
        for (Task t : group) {
            if (indegree.getOrDefault(t.id(), 0) == 0) {
                ready.add(t);
            }
        }
        List<Task> out = new ArrayList<>();
        while (!ready.isEmpty()) {
            Task t = ready.poll();
            out.add(t);
            for (String n : next.getOrDefault(t.id(), Set.of())) {
                if (indegree.merge(n, -1, Integer::sum) == 0) {
                    ready.add(byId.get(n));
                }
            }
        }
        return out.size() == group.size() ? out : List.of();
    }

    private static boolean started(Task t) {
        return t.status() != TaskStatus.PENDING || t.workspaceDir() != null;
    }

    private static Map<String, List<TaskDependency>> byTask(List<TaskDependency> rows) {
        Map<String, List<TaskDependency>> out = new HashMap<>();
        for (TaskDependency d : rows == null ? List.<TaskDependency>of() : rows) {
            out.computeIfAbsent(d.taskId(), k -> new ArrayList<>()).add(d);
        }
        return out;
    }

    /** Whether {@code taskId} awaits {@code target}, directly or through other tasks. */
    static boolean waitsOn(String taskId, String target, Map<String, List<TaskDependency>> waits) {
        return waitsOn(taskId, target, waits, new HashSet<>());
    }

    private static boolean waitsOn(String from, String target, Map<String, List<TaskDependency>> waits,
                                   Set<String> seen) {
        if (from == null || !seen.add(from)) {
            return false;
        }
        for (TaskDependency d : waits.getOrDefault(from, List.of())) {
            if (target.equals(d.dependsOn()) || waitsOn(d.dependsOn(), target, waits, seen)) {
                return true;
            }
        }
        return false;
    }

    /** One repository, however its path or URL was spelled in the tasks. */
    static String repoKey(String repo) {
        String s = repo == null ? "" : repo.strip();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.toLowerCase(java.util.Locale.ROOT).endsWith(".git")) {
            s = s.substring(0, s.length() - 4);
        }
        return s;
    }

    private static String names(List<Task> tasks) {
        String s = tasks.stream().limit(LISTED).map(t -> "「" + t.title() + "」").collect(Collectors.joining("、"));
        return tasks.size() > LISTED ? s + " 等" : s;
    }

    /** Without the owner's rule (or for tasks already started) the owner hears it once a day. */
    private void nudge(Project p, String repo, List<Task> group, boolean canOrder, Instant now) {
        String day = String.valueOf(now.getEpochSecond() / 86_400);
        String key = "conflict:" + p.id() + ":" + repo + ":" + day;
        if (notices.findByKey(p.owner(), key).isPresent()) {
            return;
        }
        String title;
        String body;
        if (canOrder) {
            title = "项目「" + p.name() + "」里同一仓库的并行任务可以先排个先后";
            body = "仓库「" + repo + "」上" + names(group) + "没有先后依赖，同时跑可能冲突。开着「代我确认」的任务参数授权时"
                    + "我可以自动把它们排成先后；也可以点开项目手动安排。";
        } else {
            title = "项目「" + p.name() + "」里同一仓库有任务在并行跑";
            body = "仓库「" + repo + "」上" + names(group) + "已经在同时进行，SuperAgent 不能给已经开始的任务排先后，"
                    + "可能需要人工协调（例如避免合并冲突）。";
        }
        notices.save(new Notice(UUID.randomUUID().toString(), p.owner(), key, Notice.Kind.NOTICE, Notice.State.OPEN,
                title, body, "SuperAgent", "project", p.id(), now, now));
    }
}
