package com.superagent.orchestrator.advance;

import com.superagent.core.advancement.AdvanceAction;
import com.superagent.core.advancement.AdvancementRun;
import com.superagent.core.advancement.AdvancementStore;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.requirement.NeedsYou;
import com.superagent.core.requirement.Requirement;
import com.superagent.core.requirement.RequirementOrigin;
import com.superagent.core.requirement.RequirementScopeProposalStore;
import com.superagent.core.requirement.RequirementStore;
import com.superagent.core.requirement.RequirementTrailStore;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.requirement.RequirementService;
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
 * The project SuperAgent's scope change action: a stuck requirement (its tasks failed for good) is reviewed once.
 * The model either proposes a new title / description, which waits for the owner to accept or keep the current
 * scope (never applied on its own), or says the failure isn't about scope and the review is noted so it isn't
 * repeated. Bounded: one requirement per project per pass, a couple of reviews per pass, at most every minute.
 */
@Component
public class ScopeCoordinator {

    private static final Logger log = LoggerFactory.getLogger(ScopeCoordinator.class);

    static final Duration SCAN_EVERY = Duration.ofMinutes(1);
    static final int MAX_PER_PASS = 2;
    private static final int MAX_FAILURES = 5;

    private final ProjectStore projects;
    private final RequirementStore requirements;
    private final RequirementTrailStore trail;
    private final TaskStore tasks;
    private final RequirementScopeProposalStore proposals;
    private final RequirementService requirementService;
    private final ScopeChangePlanner planner;
    private final AdvancementStore runs;
    private final Map<String, Instant> lastScan = new ConcurrentHashMap<>();

    public ScopeCoordinator(ProjectStore projects, RequirementStore requirements, RequirementTrailStore trail,
                            TaskStore tasks, RequirementScopeProposalStore proposals, RequirementService requirementService,
                            ScopeChangePlanner planner, AdvancementStore runs) {
        this.projects = projects;
        this.requirements = requirements;
        this.trail = trail;
        this.tasks = tasks;
        this.proposals = proposals;
        this.requirementService = requirementService;
        this.planner = planner;
        this.runs = runs;
    }

    /** One pass over the current company's projects. */
    public void tick(Instant now) {
        String company = TenantContext.current().orElse("");
        Instant last = lastScan.get(company);
        if (last != null && last.plus(SCAN_EVERY).isAfter(now)) {
            return;
        }
        lastScan.put(company, now);
        int reviews = 0;
        for (Project p : projects.list()) {
            if (reviews >= MAX_PER_PASS) {
                return;
            }
            if (p.archived() || p.owner() == null || p.owner().isBlank()) {
                continue;
            }
            reviews += plan(p, now);
        }
    }

    /** Reviews the project's first stuck requirement that has no scope review yet; how many reviews ran. */
    private int plan(Project p, Instant now) {
        Requirement r;
        try {
            r = requirements.list(p.id()).stream()
                    .filter(x -> x.needsYou() == NeedsYou.STUCK && x.approved()
                            && x.origin() != RequirementOrigin.PROPOSAL
                            && proposals.latest(p.id(), x.ref()).isEmpty())
                    .findFirst().orElse(null);
        } catch (RuntimeException e) {
            log.warn("reading requirements of project {} failed: {}", p.id(), e.getMessage());
            return 0;
        }
        if (r == null) {
            return 0;
        }
        List<String> failures = failures(p.id(), r);
        ScopeChangePlanner.Draft draft;
        try {
            draft = planner.draft(r, failures);
        } catch (RuntimeException e) {
            log.warn("reviewing the scope of requirement {} failed: {}", r.label(), e.getMessage());
            return 1; // the model was asked: stop spending this pass, try again next time
        }
        try {
            if (!draft.change()) {
                requirementService.noteScopeChecked(p.id(), r.key(), "system", draft.reason());
                return 1;
            }
            requirementService.proposeScope(p.id(), r.key(), p.owner(), "system", draft.title(), draft.description(),
                    draft.reason());
            runs.log(new AdvancementRun(UUID.randomUUID().toString(), WorkItemType.REQUIREMENT, p.id() + "|" + r.ref(),
                    p.owner(), null, AdvanceAction.CHANGE_SCOPE,
                    "为卡住的需求 " + r.label() + "「" + r.title() + "」提议改范围"
                            + (draft.reason() == null || draft.reason().isBlank() ? "" : "：" + draft.reason()),
                    draft.title(), now));
            return 1;
        } catch (RuntimeException e) {
            log.warn("recording the scope change of requirement {} failed: {}", r.label(), e.getMessage());
            return 1;
        }
    }

    private List<String> failures(String projectId, Requirement r) {
        List<String> out = new ArrayList<>();
        try {
            for (String taskId : trail.tasks(projectId, r.ref())) {
                Task t = tasks.findTask(taskId).orElse(null);
                if (t != null && t.status() == TaskStatus.ERROR) {
                    String error = t.error() == null ? "" : t.error().strip().replaceAll("\\s+", " ");
                    if (error.length() > 300) {
                        error = error.substring(0, 300) + "…";
                    }
                    out.add("「" + t.title() + "」失败：" + error);
                    if (out.size() >= MAX_FAILURES) {
                        break;
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("reading failed tasks of requirement {} failed: {}", r.label(), e.getMessage());
        }
        return out;
    }
}
