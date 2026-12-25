package com.superagent.files;

import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** Purges trashed files past the company's retention, for every company, once an hour (and on demand). */
@Component
public class FileTrashRetention {

    private static final Logger log = LoggerFactory.getLogger(FileTrashRetention.class);

    private final CompanyStore companies;
    private final FileService files;

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    public FileTrashRetention(CompanyStore companies, FileService files) {
        this.companies = companies;
        this.files = files;
    }

    @Scheduled(fixedDelayString = "${superagent.files.trash-purge-ms:3600000}",
            initialDelayString = "${superagent.files.trash-purge-initial-ms:300000}")
    public void scheduled() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:file-trash-purge", Duration.ofMinutes(30), this::purgeAll);
    }

    private void purgeAll() {
        for (Company company : companies.list()) {
            try {
                int[] purged = {0};
                TenantContext.run(company.id(), () -> purged[0] = files.purgeExpired(Instant.now()));
                if (purged[0] > 0) {
                    log.info("company {}: {} trashed file(s) purged past retention", company.id(), purged[0]);
                }
            } catch (RuntimeException e) {
                log.warn("company {}: trash purge left for the next run: {}", company.id(), e.getMessage());
            }
        }
    }

    /** One pass for the current company. */
    public int purgeNow() {
        return files.purgeExpired(Instant.now());
    }
}
