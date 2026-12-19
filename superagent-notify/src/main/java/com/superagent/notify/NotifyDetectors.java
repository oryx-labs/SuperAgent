package com.superagent.notify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.notify.NotificationDetector;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationPublisher;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStore;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.worker.Worker;
import com.superagent.core.worker.WorkerStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * The periodic checks that turn facts into alerts: a personal Worker gone offline, and tasks piling up. Each runs
 * per company inside its tenant context, keeps its threshold in the detector row, and closes its alert when the
 * condition clears. Quota alerts arrive as events and are handled by {@link QuotaAlertListener}.
 */
@Component
public class NotifyDetectors {

    private static final Logger log = LoggerFactory.getLogger(NotifyDetectors.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final NotificationStore store;
    private final NotificationPublisher publisher;
    private final WorkerStore workers;
    private final TaskStore tasks;
    private final CompanyStore companies;
    private final NotifyProperties props;

    public NotifyDetectors(NotificationStore store, NotificationPublisher publisher, WorkerStore workers,
                           TaskStore tasks, CompanyStore companies, NotifyProperties props) {
        this.store = store;
        this.publisher = publisher;
        this.workers = workers;
        this.tasks = tasks;
        this.companies = companies;
        this.props = props;
    }


    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(fixedDelayString = "${superagent.notify.detector-ms:60000}")
    public void tick() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:notify-detectors",
                java.time.Duration.ofMinutes(5), this::tickOnce);
    }

    private void tickOnce() {
        if (!props.isEnabled()) {
            return;
        }
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), this::run);
            } catch (RuntimeException e) {
                log.warn("notification detectors for company {} failed: {}", company.id(), e.getMessage(), e);
            }
        }
    }

    void run() {
        workersOffline();
        tasksBacklogged();
    }

    /** A Worker that stopped connecting: what would run on it waits until it is back. */
    private void workersOffline() {
        if (!enabled("worker_offline")) {
            return;
        }
        String companyId = TenantContext.require();
        int minutes = threshold("worker_offline", "minutes", 5);
        Instant now = Instant.now();
        // A company's own computers alert that company; the platform's shared Workers alert the operator's company.
        boolean operator = com.superagent.core.tenant.Company.DEFAULT_ID.equals(companyId);
        List<Worker> mine = workers.list().stream()
                .filter(w -> w.personal() ? companyId.equals(w.companyId()) : operator)
                .filter(w -> w.state() != Worker.State.REVOKED).toList();
        int down = 0;
        for (Worker worker : mine) {
            if (worker.state() == Worker.State.LOST) {
                Instant seen = worker.lastSeenAt() == null ? worker.createdAt() : worker.lastSeenAt();
                if (seen != null && seen.isBefore(now.minus(Duration.ofMinutes(minutes)))) {
                    down++;
                    publisher.publish(NotificationMessage.alert("worker", NotificationSeverity.MAJOR,
                            "Worker「" + worker.name() + "」离线超过 " + minutes + " 分钟",
                            "它上面的任务排着队，恢复连接后会自动继续。到「系统设置 → Workers」查看。",
                            "worker:" + worker.id() + ":offline"));
                }
            } else if (worker.state() == Worker.State.ONLINE) {
                publisher.resolve("worker:" + worker.id() + ":offline", "Worker「" + worker.name() + "」已恢复连接。");
            }
        }
        record("worker_offline", down == 0 ? "没有离线的 Worker" : down + " 个 Worker 离线");
    }

    /** Tasks that have waited longer than the threshold: either the Workers are full or something is stuck. */
    private void tasksBacklogged() {
        if (!enabled("task_backlog")) {
            return;
        }
        int max = threshold("task_backlog", "count", 20);
        int minutes = threshold("task_backlog", "minutes", 10);
        Instant before = Instant.now().minus(Duration.ofMinutes(minutes));
        long waiting = tasks.listTasks().stream()
                .filter(t -> t.status() == TaskStatus.PENDING && t.createdAt() != null && t.createdAt().isBefore(before))
                .count();
        String fingerprint = "task_backlog:" + TenantContext.require();
        if (waiting >= max) {
            publisher.publish(NotificationMessage.alert("task", NotificationSeverity.MAJOR,
                    "有 " + waiting + " 个任务排队超过 " + minutes + " 分钟",
                    "可能 Worker 都在忙或有一台离线。到「任务」看排队情况，必要时增加 Worker 容量。",
                    fingerprint));
        } else {
            publisher.resolve(fingerprint, "任务排队已恢复正常（当前 " + waiting + " 个）。");
        }
        record("task_backlog", waiting + " 个任务排队超过 " + minutes + " 分钟");
    }

    private boolean enabled(String key) {
        return store.detector(key).map(NotificationDetector::enabled).orElse(true);
    }

    private int threshold(String key, String field, int fallback) {
        String json = store.detector(key).map(NotificationDetector::thresholdJson).orElse(null);
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            JsonNode node = JSON.readTree(json);
            return node.has(field) ? node.get(field).asInt(fallback) : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private void record(String key, String value) {
        store.detector(key).ifPresent(d -> store.saveDetector(d.ran(Instant.now(), value)));
    }
}
