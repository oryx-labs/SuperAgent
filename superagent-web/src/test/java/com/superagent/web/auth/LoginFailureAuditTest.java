package com.superagent.web.auth;

import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.settings.AuditService;
import com.superagent.platform.tenant.CompanyService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A refused sign-in is written to the audit of the company it was for: the audit table is per company. */
class LoginFailureAuditTest {

    private final AuditService audit = mock(AuditService.class);
    private final CompanyService companies = mock(CompanyService.class);

    @Test
    void aWrongPasswordIsAuditedInsideItsCompany() throws Exception {
        when(companies.enabledCompany("acme")).thenReturn(Optional.of("acme"));
        AtomicReference<String> company = new AtomicReference<>();
        doAnswer(inv -> {
            company.set(TenantContext.current().orElse(null));
            return null;
        }).when(audit).recordLogin(anyString(), anyString(), anyString(), anyBoolean(), any());

        refuse("acme" + AppUserDetailsService.KEY_SEPARATOR + "ada");

        assertThat(company.get()).isEqualTo("acme");
    }

    @Test
    void anUnknownOrganizationHasNoAuditToWriteTo() throws Exception {
        when(companies.enabledCompany("nope")).thenReturn(Optional.empty());
        refuse("nope" + AppUserDetailsService.KEY_SEPARATOR + "ada");
        verify(audit, never()).recordLogin(anyString(), anyString(), anyString(), anyBoolean(), any());
    }

    private void refuse(String key) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setParameter("username", key);
        MockHttpServletResponse response = new MockHttpServletResponse();
        SecurityConfig.failureHandler(new LoginAttempts(), audit, companies)
                .onAuthenticationFailure(request, response, new BadCredentialsException("bad"));
        assertThat(response.getStatus()).isEqualTo(401);
    }
}
