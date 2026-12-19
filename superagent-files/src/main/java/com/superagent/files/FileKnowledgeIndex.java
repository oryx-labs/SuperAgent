package com.superagent.files;

import com.superagent.core.file.WorkFile;
import com.superagent.core.file.WorkFileStore;
import com.superagent.core.knowledge.KnowledgeIndex;
import com.superagent.core.knowledge.KnowledgeSourceState;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the built-in knowledge index in step with the files. A scheduled pass reconciles them per company: files
 * whose index state is missing, failed or older than the file, or whose chunks are gone, are indexed again; chunks
 * of files that no longer exist are removed. An administrator can rebuild the company's file index at once.
 */
@Component
public class FileKnowledgeIndex {

    private static final Logger log = LoggerFactory.getLogger(FileKnowledgeIndex.class);

    /** What one pass did: files indexed again, stale sources removed. */
    public record Report(int reindexed, int removed) {
    }

    private final CompanyStore companies;
    private final WorkFileStore files;
    private final FileService service;

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }
    private KnowledgeIndex index; // null without the knowledge module: nothing to keep in step

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setKnowledgeIndex(KnowledgeIndex index) {
        this.index = index;
    }

    public FileKnowledgeIndex(CompanyStore companies, WorkFileStore files, FileService service) {
        this.companies = companies;
        this.files = files;
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${superagent.files.knowledge-reconcile-ms:3600000}",
            initialDelayString = "${superagent.files.knowledge-reconcile-initial-ms:300000}")
    public void scheduled() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:file-knowledge-reconcile",
                java.time.Duration.ofMinutes(30), this::scheduledOnce);
    }

    private void scheduledOnce() {
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), this::reconcile);
            } catch (RuntimeException e) {
                log.warn("company {}: file knowledge reconcile left for the next run: {}", company.id(), e.getMessage());
            }
        }
    }

    /** One reconcile pass for the current company: fixes missing, failed and stale sources; removes orphans. */
    public Report reconcile() {
        KnowledgeIndex idx = index;
        if (idx == null) {
            return new Report(0, 0);
        }
        List<WorkFile> live = files.listAll();
        Set<String> liveIds = new LinkedHashSet<>();
        live.forEach(f -> liveIds.add(f.id()));
        int removed = removeStale(idx, liveIds);
        Map<String, KnowledgeSourceState> states = idx.states("file", liveIds);
        Set<String> indexed = idx.indexedSources("file");
        int reindexed = 0;
        for (WorkFile f : live) {
            KnowledgeSourceState state = states.get(f.id());
            boolean stale = state == null
                    || state.status() == KnowledgeSourceState.Status.FAILED
                    || !indexed.contains(f.id())
                    || (state.updatedAt() != null && f.updatedAt() != null
                            && state.updatedAt().isBefore(f.updatedAt()));
            if (stale) {
                service.indexStored(f);
                reindexed++;
            }
        }
        if (reindexed > 0 || removed > 0) {
            log.info("file knowledge reconcile: {} file(s) indexed again, {} stale source(s) removed", reindexed, removed);
        }
        return new Report(reindexed, removed);
    }

    /** Re-indexes every live file of the current company and removes stale sources. */
    public Report rebuild() {
        KnowledgeIndex idx = index;
        if (idx == null) {
            return new Report(0, 0);
        }
        List<WorkFile> live = files.listAll();
        Set<String> liveIds = new LinkedHashSet<>();
        live.forEach(f -> liveIds.add(f.id()));
        int removed = removeStale(idx, liveIds);
        for (WorkFile f : live) {
            service.indexStored(f);
        }
        log.info("file knowledge rebuilt: {} file(s), {} stale source(s) removed", live.size(), removed);
        return new Report(live.size(), removed);
    }

    private static int removeStale(KnowledgeIndex idx, Set<String> liveIds) {
        int removed = 0;
        for (String id : idx.indexedSources("file")) {
            if (!liveIds.contains(id)) {
                idx.removed("file", id);
                removed++;
            }
        }
        return removed;
    }
}
