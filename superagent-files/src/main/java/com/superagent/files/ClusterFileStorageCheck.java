package com.superagent.files;

import com.superagent.cluster.ClusterNodeService;
import com.superagent.core.file.WorkFile;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * With more than one router, files on a router's own disk can't be read from another (docs/prd/superagent-cluster.html
 * §13): a company whose new files still go to the local disk is warned about (every minute while the condition holds),
 * and with {@code superagent.cluster.require-shared-files=true} the startup is refused until it uses S3-compatible
 * storage or a shared volume.
 */
@Component
public class ClusterFileStorageCheck {

    private static final Logger log = LoggerFactory.getLogger(ClusterFileStorageCheck.class);

    private final FileStorageService storage;
    private final CompanyStore companies;
    private final ClusterNodeService nodes; // null in tests without a cluster
    private final boolean required;
    private final Set<String> warned = ConcurrentHashMap.newKeySet();

    public ClusterFileStorageCheck(FileStorageService storage, CompanyStore companies,
                                   ObjectProvider<ClusterNodeService> nodes,
                                   @Value("${superagent.cluster.require-shared-files:false}") boolean required) {
        this.storage = storage;
        this.companies = companies;
        this.nodes = nodes.getIfAvailable();
        this.required = required;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        check(true);
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void periodic() {
        check(false);
    }

    private void check(boolean startup) {
        if (nodes == null) {
            return;
        }
        int routers = nodes.routers().size();
        if (routers < 2) {
            warned.clear();
            return;
        }
        Set<String> local = new java.util.HashSet<>();
        for (Company company : companies.list()) {
            try {
                boolean onDisk = TenantContext.call(company.id(),
                        () -> WorkFile.INTERNAL.equals(storage.activeType()));
                if (onDisk) {
                    local.add(company.id());
                }
            } catch (RuntimeException e) {
                log.debug("company {}: could not check the file storage: {}", company.id(), e.getMessage());
            }
        }
        warned.retainAll(local);
        for (String company : local) {
            if (warned.add(company)) {
                String message = "company " + company + " stores files on this router's local disk, but the cluster has "
                        + routers + " routers: files saved on one router cannot be read on another. Switch to "
                        + "S3-compatible storage or a shared volume.";
                if (required && startup) {
                    throw new IllegalStateException(message);
                }
                log.error(message);
            }
        }
    }
}
