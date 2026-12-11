package com.superagent.platform.provider;

import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class ProviderStatusCheckerTest {
    @Test
    void retriesUntilWorkerReadyAndRefreshesOnlyOncePerCompany() {
        ProviderService service = mock(ProviderService.class);
        when(service.refreshLocalLoginWhenReady()).thenReturn(false, true, true);
        ProviderStatusChecker checker = new ProviderStatusChecker(null, null, service, true, 3, 3600, 3600, 600, null, null);
        try {
            TenantContext.run("company-a", () -> {
                checker.refreshLocalCodexOnce();
                checker.refreshLocalCodexOnce();
                checker.refreshLocalCodexOnce();
            });
            verify(service, times(2)).refreshLocalLoginWhenReady();
            TenantContext.run("company-b", checker::refreshLocalCodexOnce);
            verify(service, times(3)).refreshLocalLoginWhenReady();
        } finally { checker.shutdown(); }
    }
}
