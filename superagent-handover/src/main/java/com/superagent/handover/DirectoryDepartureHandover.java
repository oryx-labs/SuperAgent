package com.superagent.handover;

import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.EmployeeLeft;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Someone left the directory: what they owned goes to their direct manager, or to the company's owner when they had
 * none. The handover record names no actor — the directory made the decision.
 */
@Component
public class DirectoryDepartureHandover {

    private static final Logger log = LoggerFactory.getLogger(DirectoryDepartureHandover.class);

    private final HandoverService handover;
    private final UserStore users;
    private final CompanyStore companies;

    public DirectoryDepartureHandover(HandoverService handover, UserStore users, CompanyStore companies) {
        this.handover = handover;
        this.users = users;
        this.companies = companies;
    }

    @EventListener
    public void onLeft(EmployeeLeft left) {
        TenantContext.run(left.companyId(), () -> transfer(left.userId()));
    }

    /** Only a departure (left_at set) hands work over; a deleted account has nothing left to give. */
    void transfer(String userId) {
        User from = users.findById(userId).orElse(null);
        if (from == null || from.leftAt() == null) {
            return;
        }
        String targetId = from.managerUserId() == null || from.managerUserId().isBlank()
                ? companies.find(TenantContext.require()).map(Company::ownerUserId).orElse(null)
                : from.managerUserId();
        if (targetId == null || targetId.isBlank() || targetId.equals(from.id())) {
            return;
        }
        User to = users.findById(targetId).orElse(null);
        if (to == null || !to.enabled()) {
            return;
        }
        try {
            handover.execute(from.username(), to.username(), false, null);
        } catch (RuntimeException e) {
            log.warn("automatic handover from {} failed: {}", from.id(), e.toString());
        }
    }
}
