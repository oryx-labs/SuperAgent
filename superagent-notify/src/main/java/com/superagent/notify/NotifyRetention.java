package com.superagent.notify;

import com.superagent.core.notify.NotificationStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Drops notifications and their delivery records once they are older than the retention period. Runs daily per
 * company; the page shows what is left, so this only bounds the table.
 */
@Component
public class NotifyRetention {

    private static final Logger log = LoggerFactory.getLogger(NotifyRetention.class);

    private final NotificationStore store;
    private final CompanyStore companies;
    private final NotifyProperties props;

    public NotifyRetention(NotificationStore store, CompanyStore companies, NotifyProperties props) {
        this.store = store;
        this.companies = companies;
        this.props = props;
    }

    @Scheduled(cron = "${superagent.notify.retention-cron:0 30 3 * * *}")
    public void tick() {
        if (!props.isEnabled() || props.getRetentionDays() <= 0) {
            return;
        }
        Instant cutoff = Instant.now().minus(Duration.ofDays(props.getRetentionDays()));
        for (Company company : companies.list()) {
            try {
                int removed = TenantContext.call(company.id(), () -> store.deleteNotificationsBefore(cutoff));
                if (removed > 0) {
                    log.info("notifications older than {} days removed for company {}: {}", props.getRetentionDays(),
                            company.id(), removed);
                }
            } catch (RuntimeException e) {
                log.warn("notification retention for company {} failed: {}", company.id(), e.getMessage(), e);
            }
        }
    }
}
