package com.superagent.platform.tenant;

import com.superagent.api.settings.CompanyStatusDto;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.UserStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The company's state and limits, for the read-only card on the company page: the platform system owns them, so
 * nothing here writes. Usage (accounts, running tasks, tokens this month) is where the company stands now.
 */
@Service
public class CompanyStatusService {

    private static final Logger log = LoggerFactory.getLogger(CompanyStatusService.class);

    private final CompanyStore companies;
    private final UserStore users;
    private final TaskStore tasks;
    private final QuotaService quotas;

    public CompanyStatusService(CompanyStore companies, UserStore users, TaskStore tasks, QuotaService quotas) {
        this.companies = companies;
        this.users = users;
        this.tasks = tasks;
        this.quotas = quotas;
    }

    public CompanyStatusDto status() {
        String companyId = TenantContext.require();
        Company company = companies.find(companyId).orElse(null);
        QuotaService.Limits limits = quotas.limits();
        int userCount = users.listUsers().size();
        int running = (int) tasks.listTasks().stream().filter(t -> t.status() == TaskStatus.RUNNING).count();
        long tokens = 0;
        try {
            tokens = quotas.tokensThisMonth();
        } catch (RuntimeException e) {
            log.warn("company status: token usage unavailable for {}: {}", companyId, e.toString());
        }
        return new CompanyStatusDto(company != null && company.enabled(), limits.maxUsers(),
                limits.maxRunningTasks(), limits.monthlyTokens(), userCount, running, tokens);
    }
}
