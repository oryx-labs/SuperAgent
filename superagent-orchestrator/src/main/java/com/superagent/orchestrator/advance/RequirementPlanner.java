package com.superagent.orchestrator.advance;

import com.superagent.api.task.CreateTaskRequest;
import com.superagent.api.task.TaskDto;
import com.superagent.core.advancement.AdvanceAction;
import com.superagent.core.advancement.AdvancementRun;
import com.superagent.core.advancement.AdvancementStore;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import com.superagent.core.proxyconfirm.ConfirmType;
import com.superagent.core.proxyconfirm.ProxyConfirmGate;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.requirement.Requirement;
import com.superagent.core.tenant.TenantContext;
import com.superagent.orchestrator.ProxyConfirmService;
import com.superagent.project.ProjectService;
import com.superagent.requirement.RequirementService;
import com.superagent.task.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The project SuperAgent's planning action: an approved, to-do requirement of a project that isn't waiting on
 * anything is turned into tasks for the project's lead agent, linked to the requirement. When a split planner is
 * available the requirement may become a plan of up to three tasks with dependencies ("after"); a simple or
 * unplannable one stays a single task. Planning stays the owner's unless their rule lets SuperAgent do it ("代我确认"
 * → task parameters); otherwise the owner gets one nudge a day to start it themselves. Bounded: one requirement per
 * project per scan, a few tasks per pass, at most every minute.
 */
@Component
public class RequirementPlanner {

    private static final Logger log = LoggerFactory.getLogger(RequirementPlanner.class);

    static final Duration SCAN_EVERY = Duration.ofMinutes(1);
    static final int MAX_PER_PASS = 3;

    private final ProjectStore projects;
    private final ProjectService projectService;
    private final RequirementService requirements;
    private final TaskService tasks;
    private final ProxyConfirmService rules;
    private final AdvancementStore runs;
    private final NoticeStore notices;
    private final Map<String, Instant> lastScan = new ConcurrentHashMap<>();
    private TaskSplitPlanner splitter; // null in tests: every requirement becomes one task

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSplitter(TaskSplitPlanner splitter) {
        this.splitter = splitter;
    }

    public RequirementPlanner(ProjectStore projects, ProjectService projectService, RequirementService requirements,
                              TaskService tasks, ProxyConfirmService rules, AdvancementStore runs, NoticeStore notices) {
        this.projects = projects;
        this.projectService = projectService;
        this.requirements = requirements;
        this.tasks = tasks;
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
        int created = 0;
        for (Project p : projects.list()) {
            if (created >= MAX_PER_PASS) {
                return;
            }
            if (p.archived() || p.owner() == null || p.owner().isBlank()) {
                continue;
            }
            created += plan(p, now, MAX_PER_PASS - created);
        }
    }

    /** Plans the project's first ready requirement; how many tasks were created. */
    private int plan(Project p, Instant now, int budget) {
        List<Requirement> ready;
        try {
            ready = requirements.readyToPlan(p.id());
        } catch (RuntimeException e) {
            log.warn("reading requirements of project {} failed: {}", p.id(), e.getMessage());
            return 0;
        }
        if (ready.isEmpty()) {
            return 0;
        }
        String lead = projectService.leadOf(p.id());
        if (lead == null) {
            return 0; // a project without its lead agent has nobody to hand it to
        }
        Requirement r = ready.get(0);
        ProxyConfirmGate.Decision decision = rules.decide(p.owner(), p.id(), ConfirmType.TASK_PARAMS,
                "requirement", r.ref(), Map.of("openParams", 0));
        if (!decision.confirmed()) {
            nudge(p, r, now);
            return 0;
        }
        List<TaskSplitPlanner.PlannedTask> planned = splitPlan(r);
        if (planned.isEmpty()) {
            planned = List.of(new TaskSplitPlanner.PlannedTask(r.title(), brief(r), List.of()));
        } else if (planned.size() > budget) {
            return 0; // the whole plan goes in one pass; wait for the next one rather than split it across passes
        }
        try {
            List<String> created = new ArrayList<>();
            for (TaskSplitPlanner.PlannedTask spec : planned) {
                List<String> after = spec.dependsOn().stream().filter(d -> d >= 0 && d < created.size())
                        .map(created::get).distinct().toList();
                TaskDto task = tasks.create(new CreateTaskRequest(spec.title(), spec.brief(), "TASK_FORM", null, null,
                        null, null, null, null, null, null, null, after, null, r.key(), null, p.id(), null),
                        p.owner(), lead);
                created.add(task.id());
            }
            if (created.isEmpty()) {
                return 0;
            }
            boolean single = created.size() == 1;
            runs.log(new AdvancementRun(UUID.randomUUID().toString(), WorkItemType.REQUIREMENT, p.id() + "|" + r.key(),
                    p.owner(), null, AdvanceAction.SPLIT,
                    single ? "为需求 " + r.label() + "「" + r.title() + "」建了任务"
                            : "把需求 " + r.label() + "「" + r.title() + "」拆成 " + created.size() + " 个任务并排好依赖",
                    single ? created.get(0) : String.join(",", created), now));
            return created.size();
        } catch (RuntimeException e) {
            log.warn("planning requirement {} of project {} failed: {}", r.key(), p.id(), e.getMessage());
            return 0;
        }
    }

    /** The planner's tasks for the requirement, or none when there is no planner or its plan is unusable. */
    private List<TaskSplitPlanner.PlannedTask> splitPlan(Requirement r) {
        if (splitter == null) {
            return List.of();
        }
        try {
            List<TaskSplitPlanner.PlannedTask> plan = splitter.plan(r);
            return plan == null ? List.of() : plan.stream()
                    .filter(t -> t != null && t.title() != null && !t.title().isBlank())
                    .limit(TaskSplitPlanner.MAX_TASKS).toList();
        } catch (RuntimeException e) {
            log.warn("planning the split of requirement {} failed: {}", r.key(), e.getMessage());
            return List.of();
        }
    }

    private static String brief(Requirement r) {
        return r.description() == null || r.description().isBlank() ? r.title() : r.description();
    }

    /** Without the owner's rule to plan for them, the owner is nudged once a day to start it. */
    private void nudge(Project p, Requirement r, Instant now) {
        String day = String.valueOf(now.getEpochSecond() / 86_400);
        String key = "requirement-plan:" + p.id() + ":" + r.key() + ":" + day;
        if (notices.findByKey(p.owner(), key).isPresent()) {
            return;
        }
        String title = "需求 " + r.label() + "「" + r.title() + "」可以开始了";
        String reason = "项目「" + p.name() + "」的这条需求已批准、还没有任务；点开需求看板可以开始开发。";
        notices.save(new Notice(UUID.randomUUID().toString(), p.owner(), key, Notice.Kind.NOTICE, Notice.State.OPEN,
                title, reason, "SuperAgent", "requirement", p.id() + "|" + r.key(), now, now));
    }
}
