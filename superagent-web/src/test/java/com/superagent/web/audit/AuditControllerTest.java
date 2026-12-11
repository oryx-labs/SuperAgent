package com.superagent.web.audit;

import com.superagent.core.audit.AuditEvent;
import com.superagent.core.audit.AuditEventStore;
import com.superagent.core.audit.AuditQuery;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.settings.AuditService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuditControllerTest {

    private final List<AuditQuery> asked = new ArrayList<>();
    private final List<AuditEvent> rows = new ArrayList<>();
    private MockMvc mvc;

    /** In the real app the request's filter sets the company; here the request itself carries it. */
    private static RequestPostProcessor tenant(String companyId) {
        return request -> {
            TenantContext.set(companyId);
            return request;
        };
    }

    private static UsernamePasswordAuthenticationToken auth(String user, String role) {
        return UsernamePasswordAuthenticationToken.authenticated(user, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    @Test
    void unauthenticatedRequestsCannotListEveryoneAndOwnersCanSeeTheCompany() throws Exception {
        mvc.perform(get("/api/v1/audit").with(tenant("acme"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/audit").with(tenant("acme")).principal(auth("u-1", "OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(3));
    }

    @BeforeEach
    void setUp() {
        AuditService audit = new AuditService(new AuditEventStore() {
            @Override public void append(AuditEvent event) {
                rows.add(event);
            }

            @Override public AuditPage query(AuditQuery q) {
                asked.add(q);
                List<AuditEvent> hit = rows.stream()
                        .filter(e -> q.actions().isEmpty() || q.actions().contains(e.action()))
                        .filter(e -> q.actor() == null || q.actor().equals(e.actor()))
                        .toList();
                hit = new ArrayList<>(hit);
                java.util.Collections.reverse(hit);
                return new AuditPage(hit, hit.size(), Math.max(1, q.page()), Math.max(1, q.size()));
            }
        });
        mvc = MockMvcBuilders.standaloneSetup(new AuditController(audit)).build();
        TenantContext.run("acme", () -> {
            audit.recordLogin("u-1", "u-1", "phone", true, null);
            audit.recordLogin("u-2", "u-2", "phone", true, null);
            audit.recordChange("u-2", "company", "company.name", "a", "b");
        });
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void anAdminSeesTheWholeCompanyAndMayFilter() throws Exception {
        mvc.perform(get("/api/v1/audit").param("page", "1").param("size", "20")
                        .with(tenant("acme")).principal(auth("u-2", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.items[0].action").value("settings.update"));

        mvc.perform(get("/api/v1/audit").param("action", "auth.login").param("actor", "u-1")
                        .with(tenant("acme")).principal(auth("u-2", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].actor").value("u-1"));
    }

    @Test
    void aMemberOnlyGetsTheirOwnSignInsWhateverTheyAsk() throws Exception {
        mvc.perform(get("/api/v1/audit").param("actor", "u-2").param("action", "settings.update")
                        .with(tenant("acme")).principal(auth("u-1", "USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].actor").value("u-1"));

        AuditQuery q = asked.get(asked.size() - 1);
        assertThat(q.actor()).isEqualTo("u-1");
        assertThat(q.actions()).containsExactly("auth.login");
    }

    @Test
    void aBadTimeIsRejected() throws Exception {
        mvc.perform(get("/api/v1/audit").param("from", "yesterday")
                        .with(tenant("acme")).principal(auth("u-2", "ADMIN")))
                .andExpect(status().isBadRequest());
    }
}
