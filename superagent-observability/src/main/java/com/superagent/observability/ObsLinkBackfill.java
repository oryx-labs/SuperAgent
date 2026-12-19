package com.superagent.observability;

import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.project.ProjectAccess;
import com.superagent.core.task.TaskAgentStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Task traces from before a trace recorded its agent and project get them from the task's own links, so the
 * overview's drill-down can group them in SQL. New traces carry both from the start; this goes over the older ones
 * once after the server starts (and daily after, for any that were missed).
 */
@Component
public class ObsLinkBackfill {

    private static final Logger log = LoggerFactory.getLogger(ObsLinkBackfill.class);
    static final int BATCH = 500;

    private final ObservabilityStore store;
    private final CompanyStore companies;
    private TaskAgentStore taskAgents;
    private ProjectAccess projects;

    public ObsLinkBackfill(ObservabilityStore store, CompanyStore companies) {
        this.store = store;
        this.companies = companies;
    }

    @Autowired(required = false)
    void setTaskAgents(TaskAgentStore taskAgents) {
        this.taskAgents = taskAgents;
    }

    @Autowired(required = false)
    void setProjects(ProjectAccess projects) {
        this.projects = projects;
    }


    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(initialDelayString = "${superagent.observability.backfill-delay-ms:60000}",
            fixedDelayString = "${superagent.observability.backfill-interval-ms:86400000}")
    public void tick() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:obs-link-backfill",
                java.time.Duration.ofMinutes(30), this::tickOnce);
    }

    private void tickOnce() {
        if (taskAgents == null && projects == null) {
            return;
        }
        for (Company company : companies.list()) {
            try {
                int n = TenantContext.call(company.id(), this::fill);
                if (n > 0) {
                    log.info("observability: filled agent / project on {} task traces of company {}", n, company.id());
                }
            } catch (RuntimeException e) {
                log.warn("observability backfill for company {} failed: {}", company.id(), e.getMessage(), e);
            }
        }
    }

    /** Walks the company's task traces missing a link, newest first, a batch at a time; returns how many it changed. */
    int fill() {
        Instant before = Instant.now();
        int changed = 0;
        while (true) {
            List<ObsTrace> batch = store.tracesMissingLinks(before, BATCH);
            for (ObsTrace t : batch) {
                String agent = blank(t.agentId()) ? find(() -> taskAgents == null ? Optional.empty()
                        : taskAgents.agentOf(t.subjectId())) : t.agentId();
                String project = blank(t.projectId()) ? find(() -> projects == null ? Optional.empty()
                        : projects.projectOfTask(t.subjectId())) : t.projectId();
                if (!Objects.equals(agent, t.agentId()) && !blank(agent)
                        || !Objects.equals(project, t.projectId()) && !blank(project)) {
                    store.setTraceLinks(t.id(), agent, project);
                    changed++;
                }
            }
            if (batch.size() < BATCH) {
                return changed;
            }
            before = batch.get(batch.size() - 1).startedAt();
        }
    }

    private static String find(Supplier<Optional<String>> lookup) {
        try {
            return lookup.get().orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
