package com.superagent.permission;

import com.superagent.core.audit.AuditEvent;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.permission.Decision;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.tenant.TenantContext;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Writes permission decisions into the company's audit trail as {@code permission.allow} / {@code permission.deny}
 * events (detail: action, source, rule, cache, duration, context, reason). A check never waits on the audit write:
 * decisions go through a bounded queue and one writer thread; when the queue is full the record is dropped and
 * counted, so authorization keeps deciding.
 */
@Component
public class AuditLogPermissionAudit implements PermissionAudit {

    private static final Logger log = LoggerFactory.getLogger(AuditLogPermissionAudit.class);
    public static final String ALLOW_ACTION = "permission.allow";
    public static final String DENY_ACTION = "permission.deny";
    private static final int QUEUE = 10_000;
    private static final int DETAIL_CHARS = 1000;

    private final AuditRecorder audit;
    private final BlockingQueue<Pending> queue = new ArrayBlockingQueue<>(QUEUE);
    private final AtomicLong dropped = new AtomicLong();
    private volatile boolean running;
    private Thread worker;

    private record Pending(String companyId, String actor, String action, String targetType, String targetId,
                           String result, String detail) {
    }

    public AuditLogPermissionAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    @PostConstruct
    void start() {
        if (running) {
            return;
        }
        running = true;
        worker = new Thread(this::drainLoop, "permission-audit");
        worker.setDaemon(true);
        worker.start();
    }

    @PreDestroy
    void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
    }

    /** How many decisions were dropped because the queue was full since this process started. */
    public long dropped() {
        return dropped.get();
    }

    @Override
    public void record(String companyId, PermissionRequest request, Decision decision, long durationMs) {
        if (companyId == null || companyId.isBlank() || decision == null) {
            return;
        }
        String actor = request != null && request.subject() != null && request.subject().userId() != null
                ? request.subject().userId() : AuditRecorder.SYSTEM;
        String allowed = decision.allowed() ? "allow" : "deny";
        String action = decision.allowed() ? ALLOW_ACTION : DENY_ACTION;
        StringBuilder detail = new StringBuilder();
        detail.append("result=").append(allowed);
        detail.append("; source=").append(decision.source() == null ? "-" : decision.source());
        detail.append("; rule=").append(decision.ruleId() == null ? "-" : decision.ruleId());
        detail.append("; cached=").append(decision.cached());
        detail.append("; ms=").append(Math.max(0, durationMs));
        if (request != null) {
            if (request.action() != null) {
                detail.append("; action=").append(request.action());
            }
            if (request.subject() != null && request.subject().agentId() != null) {
                detail.append("; agent=").append(request.subject().agentId());
            }
            Map<String, Object> context = request.context();
            if (context != null && !context.isEmpty()) {
                detail.append("; context=").append(new TreeMap<>(context));
            }
        }
        if (decision.reason() != null && !decision.reason().isBlank()) {
            detail.append("; reason=").append(decision.reason());
        }
        String text = detail.length() > DETAIL_CHARS ? detail.substring(0, DETAIL_CHARS) : detail.toString();
        Pending p = new Pending(companyId, clip(actor, 190), action,
                request != null && request.resource() != null ? clip(request.resource().type(), 64) : null,
                request != null && request.resource() != null ? clip(request.resource().id(), 190) : null,
                decision.allowed() ? AuditEvent.SUCCESS : AuditEvent.FAILURE, text);
        if (!queue.offer(p)) {
            dropped.incrementAndGet();
            if (dropped.get() % 1000 == 1) {
                log.warn("permission audit queue full; dropped {} decision records so far", dropped.get());
            }
        }
    }

    private void drainLoop() {
        while (running || !queue.isEmpty()) {
            try {
                Pending p = queue.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (p == null) {
                    continue;
                }
                write(p);
            } catch (InterruptedException e) {
                if (!running) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private void write(Pending p) {
        try {
            TenantContext.run(p.companyId(), () -> audit.recordOutcome(p.actor(), p.action(), p.targetType(),
                    p.targetId(), null, p.result(), p.detail()));
        } catch (RuntimeException e) {
            log.warn("permission audit write failed ({} {}): {}", p.action(), p.targetId(), e.toString());
        }
    }

    private static String clip(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
