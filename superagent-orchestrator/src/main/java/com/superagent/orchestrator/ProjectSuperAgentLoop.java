package com.superagent.orchestrator;

import com.superagent.cluster.ClusterJobService;
import com.superagent.cluster.ClusterJobs;
import com.superagent.platform.tenant.CompanyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Drives the project SuperAgents' command queues: every few seconds, one node (cluster lease) asks each company's
 * projects for pending commands and starts a background round where there are any.
 */
@Component
public class ProjectSuperAgentLoop {

    private static final Logger log = LoggerFactory.getLogger(ProjectSuperAgentLoop.class);

    private final CompanyService companies;
    private final ProjectSuperAgentService service;
    private ClusterJobService cluster; // null in tests: runs on this node

    public ProjectSuperAgentLoop(CompanyService companies, ProjectSuperAgentService service) {
        this.companies = companies;
        this.service = service;
    }

    @Autowired(required = false)
    void setCluster(ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(fixedDelayString = "${superagent.project-superagent.tick-millis:5000}",
            initialDelayString = "${superagent.project-superagent.tick-millis:5000}")
    public void tick() {
        ClusterJobs.run(cluster, "job:project-superagent-loop", java.time.Duration.ofMinutes(2), () -> {
            try {
                companies.forEach(service::tick);
            } catch (RuntimeException e) {
                log.warn("project superagent tick failed: {}", e.getMessage(), e);
            }
        });
    }

    /** Once a day: handled commands older than the keep window are removed. */
    @Scheduled(fixedDelay = 86_400_000L, initialDelay = 600_000L)
    public void purge() {
        ClusterJobs.run(cluster, "job:project-command-purge", java.time.Duration.ofMinutes(10), () -> {
            try {
                companies.forEach(service::purgeHandled);
            } catch (RuntimeException e) {
                log.warn("project command purge failed: {}", e.getMessage(), e);
            }
        });
    }
}
