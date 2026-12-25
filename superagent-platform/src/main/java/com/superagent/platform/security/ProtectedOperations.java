package com.superagent.platform.security;

import com.superagent.cluster.ClusterJobService;
import com.superagent.cluster.ClusterJobs;
import com.superagent.core.security.ProtectedOperation;
import com.superagent.core.security.ProtectedOperationStore;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Protected external operations (docs/superagent-agent-security.html §5.4): a side-effecting call (merge, push,
 * create PR, send message, write document, call a connector write tool) is written down first, then claimed with a
 * conditional update, then run, then finished. A retry of the same task operation reuses the same row
 * ({@code operationKey}); a row stuck in EXECUTING is moved to UNKNOWN rather than sent again blindly. When the row
 * can't be written, the operation doesn't run: the record is not allowed to fail silently.
 */
@Service
public class ProtectedOperations {

    /** How long an EXECUTING operation may stay un-reported before it is treated as UNKNOWN. */
    public static final Duration EXECUTING_GRACE = Duration.ofMinutes(10);

    private static final Logger log = LoggerFactory.getLogger(ProtectedOperations.class);

    private final ObjectProvider<ProtectedOperationStore> store;
    private CompanyStore companies; // null in tests: no company walk
    private ClusterJobService cluster; // null in tests: runs on this node
    private com.superagent.platform.settings.AuditService audit; // null in tests: nothing logged

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAudit(com.superagent.platform.settings.AuditService audit) {
        this.audit = audit;
    }

    public ProtectedOperations(ObjectProvider<ProtectedOperationStore> store) {
        this.store = store;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCompanies(CompanyStore companies) {
        this.companies = companies;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(ClusterJobService cluster) {
        this.cluster = cluster;
    }

    /** Sweeps operations left in EXECUTING past the grace to UNKNOWN; one node per round (cluster lease). */
    @Scheduled(fixedDelayString = "${superagent.security.protected-operation-expire-ms:60000}",
            initialDelayString = "${superagent.security.protected-operation-expire-initial-ms:30000}")
    public void sweep() {
        ClusterJobs.run(cluster, "job:protected-operation-expire", java.time.Duration.ofMinutes(5), this::expire);
    }

    /**
     * Records the operation (or finds the one a previous attempt recorded under the same key) and returns it.
     * Throws when it cannot be recorded: the caller must not run the operation then.
     */
    public ProtectedOperation open(String operationKey, String taskId, String step, String userId, String credential,
                                   String tool, String target, String paramsJson, String contentVersion,
                                   boolean needsApproval) {
        ProtectedOperationStore s = store == null ? null : store.getIfAvailable();
        if (s == null) {
            // Fail closed: an operation that can't be written down doesn't run (docs §5.4).
            throw new IllegalStateException("protected operation store unavailable");
        }
        Optional<ProtectedOperation> existing = s.findByKey(operationKey);
        if (existing.isPresent()) {
            return existing.get();
        }
        Instant now = Instant.now();
        ProtectedOperation op = new ProtectedOperation(UUID.randomUUID().toString(), operationKey, taskId, step,
                userId, credential, tool, target, paramsJson, contentVersion,
                needsApproval ? ProtectedOperation.PENDING_APPROVAL : ProtectedOperation.APPROVED, null, null, null,
                now, now);
        s.insert(op);
        return op;
    }

    /** A person approved a pending operation ({@code actor}: who). False when it wasn't pending any more. */
    public boolean approve(String id, String actor) {
        boolean moved = transition(id, Set.of(ProtectedOperation.PENDING_APPROVAL), ProtectedOperation.APPROVED,
                actor, null, null);
        if (moved && audit != null) {
            find(id).ifPresent(op -> audit.record(actor, "protected_operation.approve", "protected_operation", id,
                    op.tool(), "approved by " + actor));
        }
        return moved;
    }

    /**
     * Claims the right to execute: only one caller moves an APPROVED (or a definitively FAILED, retried) operation
     * to EXECUTING. One already SUCCEEDED or left UNKNOWN can't be claimed again.
     */
    public boolean claim(String id) {
        return transition(id, Set.of(ProtectedOperation.APPROVED, ProtectedOperation.FAILED),
                ProtectedOperation.EXECUTING, null, null, null);
    }

    public boolean succeed(String id, String externalId, String result) {
        return transition(id, Set.of(ProtectedOperation.EXECUTING), ProtectedOperation.SUCCEEDED, null, externalId,
                result);
    }

    public boolean fail(String id, String result) {
        return transition(id, Set.of(ProtectedOperation.EXECUTING), ProtectedOperation.FAILED, null, null, result);
    }

    public boolean unknown(String id, String result) {
        return transition(id, Set.of(ProtectedOperation.EXECUTING), ProtectedOperation.UNKNOWN, null, null, result);
    }

    /** Moves operations left in EXECUTING past the grace to UNKNOWN (per company); returns how many. */
    public int expire() {
        ProtectedOperationStore s = store == null ? null : store.getIfAvailable();
        if (s == null) {
            return 0;
        }
        Instant now = Instant.now();
        String cutoff = now.minus(EXECUTING_GRACE).toString();
        if (companies == null) {
            return s.expire(cutoff, now).size();
        }
        int n = 0;
        for (var company : companies.list()) {
            try {
                int[] found = {0};
                TenantContext.run(company.id(), () -> found[0] = s.expire(cutoff, now).size());
                if (found[0] > 0) {
                    log.info("company {}: {} protected operation(s) left in EXECUTING moved to UNKNOWN", company.id(),
                            found[0]);
                }
                n += found[0];
            } catch (RuntimeException e) {
                log.warn("company {}: could not expire protected operations: {}", company.id(), e.getMessage());
            }
        }
        return n;
    }

    /** The recorded operation for {@code id}, if there is a store. */
    public Optional<ProtectedOperation> find(String id) {
        ProtectedOperationStore s = store == null ? null : store.getIfAvailable();
        return s == null || id == null ? Optional.empty() : s.find(id);
    }

    private boolean transition(String id, Set<String> from, String to, String approval, String externalId,
                               String result) {
        if (id == null) {
            return false;
        }
        ProtectedOperationStore s = store == null ? null : store.getIfAvailable();
        if (s == null) {
            return false; // fail closed: nothing can be claimed or completed without the record
        }
        return s.transition(id, from, to, approval, externalId, result, Instant.now());
    }
}
