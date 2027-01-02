package com.superagent.task;

import com.superagent.platform.tenant.CompanyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Runs new tasks. Creating a task only records it; this picks waiting tasks up in the order they were made and
 * hands each to {@link TaskService#admit}, which chooses its model and gets it a session. Woken at once when a task
 * is recorded, and looks anyway every {@code sweep-seconds}, so nothing waits forever (after a restart, say).
 * A complex task's subtasks are held back to its parallel limit, and a complex task whose subtasks have all finished
 * is set to sum them up.
 */
@Component("superagentTaskScheduler")
class TaskScheduler {

    private static final Logger log = LoggerFactory.getLogger(TaskScheduler.class);
    /**
     * Tasks are admitted, run and watched on one node: the holder of this lease (the session pool, queues and running
     * turns are in its memory). Others only record tasks; the holder picks them up on its next pass.
     */
    static final String LEASE = com.superagent.cluster.ClusterJobs.TASK_SCHEDULER;
    /** How long the holder keeps it between passes: past the sweep (30s), and the failover delay. */
    static final java.time.Duration HOLD = java.time.Duration.ofSeconds(90);

    private final TaskService tasks;
    private final long sweepSeconds;
    private final Semaphore wake = new Semaphore(0);
    private volatile boolean running = true;

    private final CompanyService companies;

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    TaskScheduler(CompanyService companies, TaskService tasks, @Value("${superagent.task.scheduler.sweep-seconds:30}") long sweepSeconds) {
        this.companies = companies;
        this.tasks = tasks;
        this.sweepSeconds = Math.max(1, sweepSeconds);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void wakeOnWorkerOnline(com.superagent.worker.hub.WorkerRegistry registry) {
        registry.onOnline(wake::release);
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        tasks.useScheduler(wake::release);
        Thread t = new Thread(this::loop, "task-scheduler");
        t.setDaemon(true);
        t.start();
        log.info("task scheduler started (sweep every {}s)", sweepSeconds);
    }

    private void loop() {
        while (running) {
            try {
                com.superagent.cluster.ClusterJobs.run(cluster, LEASE, HOLD, () -> companies.forEach(() -> {
                    tasks.sumUpFinished(); // complex tasks whose subtasks are all done carry on
                    tasks.followUps();     // tasks waiting on the outside (a pull request): look whether it changed
                    for (var task : tasks.awaitingAdmission()) {
                        tasks.admit(task);
                    }
                }));
            } catch (RuntimeException e) {
                log.warn("task scheduler pass failed", e);
            }
            try {
                wake.tryAcquire(sweepSeconds, TimeUnit.SECONDS);
                wake.drainPermits();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @jakarta.annotation.PreDestroy
    void stop() {
        running = false;
        wake.release();
    }
}
