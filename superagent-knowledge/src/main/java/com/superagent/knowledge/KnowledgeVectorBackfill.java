package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import com.superagent.core.knowledge.KnowledgeChunkStore.ChunkVector;
import com.superagent.core.tenant.Company;
import com.superagent.core.usage.UsageContext;
import com.superagent.core.usage.UsageRecorder;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Fills in vectors that indexing could not compute (no model yet, the endpoint failed, a model change), one batch
 * per company per run. Runs only where a company has an embedding model configured; companies without one cost
 * nothing.
 */
@Component
public class KnowledgeVectorBackfill {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeVectorBackfill.class);
    static final int BATCH = 32;

    private final CompanyStore companies;
    private final KnowledgeChunkStore chunks;
    private final KnowledgeEmbeddingService embeddings;
    private final UsageRecorder usage;
    private KnowledgeSearchSettings settings; // optional: vectors off means nothing to backfill

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    public KnowledgeVectorBackfill(CompanyStore companies, KnowledgeChunkStore chunks,
                                   KnowledgeEmbeddingService embeddings, UsageRecorder usage) {
        this.companies = companies;
        this.chunks = chunks;
        this.embeddings = embeddings;
        this.usage = usage;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSearchSettings(KnowledgeSearchSettings settings) {
        this.settings = settings;
    }

    @Scheduled(fixedDelayString = "${superagent.knowledge.vector-backfill-ms:600000}",
            initialDelayString = "${superagent.knowledge.vector-backfill-initial-ms:120000}")
    public void run() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:knowledge-vector-backfill",
                java.time.Duration.ofMinutes(10), this::runOnce);
    }

    private void runOnce() {
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), this::oneBatch);
            } catch (RuntimeException e) {
                log.warn("company {}: knowledge vectors left for the next run: {}", company.id(), e.getMessage());
            }
        }
    }

    /** One batch for the current company; a no-op when it has no embedding model or nothing is missing. */
    void oneBatch() {
        if (settings != null && KnowledgeSearchSettings.OFF.equals(settings.current().vectorMode())) {
            return;
        }
        KnowledgeEmbeddingService.Config config = embeddings.config().orElse(null);
        if (config == null) {
            return;
        }
        List<KnowledgeChunk> missing = chunks.missingVectors(config.model(), BATCH);
        if (missing.isEmpty()) {
            return;
        }
        long tokens = 0;
        RuntimeException firstError = null;
        // Saved as each small slice comes back: vectors already paid for are kept, and one bad passage or too-large
        // batch does not throw away the rest of this run.
        for (int from = 0; from < missing.size(); from += KnowledgeEmbeddingService.PER_REQUEST) {
            List<KnowledgeChunk> slice = missing.subList(from,
                    Math.min(missing.size(), from + KnowledgeEmbeddingService.PER_REQUEST));
            try {
                KnowledgeEmbeddingService.EmbeddingResult embedded =
                        embeddings.embedAll(slice.stream().map(KnowledgeChunk::text).toList());
                List<ChunkVector> out = new ArrayList<>(slice.size());
                for (int i = 0; i < slice.size(); i++) {
                    float[] vector = embedded.vectors().get(i);
                    out.add(new ChunkVector(slice.get(i).id(), config.model(), vector.length, vector));
                }
                chunks.saveVectors(out);
                tokens += embedded.tokens();
            } catch (RuntimeException e) {
                if (firstError == null) {
                    firstError = e;
                }
            }
        }
        if (tokens > 0) {
            usage.record(new UsageContext(null, UsageContext.SOURCE_KNOWLEDGE, null, null, null, null),
                    "[{\"model\":\"" + config.model().replace("\\", "\\\\").replace("\"", "\\\"")
                            + "\",\"input\":" + tokens + "}]");
        }
        if (firstError != null) {
            throw firstError;
        }
    }
}
