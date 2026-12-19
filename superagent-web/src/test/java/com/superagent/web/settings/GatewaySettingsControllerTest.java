package com.superagent.web.settings;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.api.ApiPaths;
import com.superagent.api.gateway.GatewaySettingsDtos;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.gateway.GatewayPolicyService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Admin entry {@code GET/PUT /api/v1/settings/gateway}: tenant isolation and JSON partial-update mapping.
 * ADMIN-only enforcement is covered by {@link GatewaySettingsSecurityTest}.
 */
class GatewaySettingsControllerTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Test
    void putLimitsSavesThemForTheCallerCompanyOnly() throws Exception {
        TenantStore store = new TenantStore();
        GatewayPolicyService policy = new GatewayPolicyService(store);
        GatewaySettingsController controller = new GatewaySettingsController(policy);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .addFilters(new FixedTenantFilter("co-a"))
                .build();
        mvc.perform(put(ApiPaths.SETTINGS_GATEWAY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"limits\":{\"userRequestsPerMinute\":20,\"userConcurrency\":2,"
                                + "\"companyRequestsPerMinute\":200,\"companyConcurrency\":8}}"))
                .andExpect(status().isOk());
        TenantContext.run("co-a", () -> {
            var view = controller.get().data();
            assertThat(view.limits()).isEqualTo(new GatewaySettingsDtos.Limits(20, 2, 200, 8));
            assertThat(view.limitsInherited()).isFalse();
            assertThat(view.reportMode()).isEqualTo("LEGACY");
        });
        TenantContext.run("co-b", () -> {
            assertThat(controller.get().data().limitsInherited()).isTrue();
            assertThat(controller.get().data().reportMode()).isEqualTo("LEGACY");
        });

        TenantContext.run("co-a", () -> {
            var switched = controller.update(new GatewaySettingsDtos.Update("gateway_primary", null)).data();
            assertThat(switched.reportMode()).isEqualTo("GATEWAY_PRIMARY");
            assertThat(switched.limits()).isEqualTo(new GatewaySettingsDtos.Limits(20, 2, 200, 8));
            assertThatThrownBy(() -> controller.update(new GatewaySettingsDtos.Update("bogus", null)))
                    .isInstanceOf(IllegalArgumentException.class);
        });
    }

    @Test
    void jsonOmitNullAndUnknownFieldsAreHarmless() throws Exception {
        TenantStore store = new TenantStore();
        GatewayPolicyService policy = new GatewayPolicyService(store);
        GatewaySettingsController controller = new GatewaySettingsController(policy);

        assertThat(mapper.readValue("{}", GatewaySettingsDtos.Update.class).reportMode()).isNull();
        assertThat(mapper.readValue("{\"reportMode\":null}", GatewaySettingsDtos.Update.class).reportMode()).isNull();

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .addFilters(new FixedTenantFilter("co-a"))
                .build();

        mvc.perform(put(ApiPaths.SETTINGS_GATEWAY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        TenantContext.run("co-a", () -> {
            assertThat(policy.limitsInherited()).isTrue();
            assertThat(policy.get().reportMode().name()).isEqualTo("LEGACY");
        });

        // Old clients may still send managedClis: ignored, nothing written.
        mvc.perform(put(ApiPaths.SETTINGS_GATEWAY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"managedClis\":[\"claude\"],\"reportMode\":\"SHADOW\"}"))
                .andExpect(status().isOk());
        TenantContext.run("co-a", () -> assertThat(policy.get().reportMode().name()).isEqualTo("SHADOW"));
    }

    /** Standalone MockMvc requests need a company for {@link GatewayPolicyService}. */
    static final class FixedTenantFilter extends OncePerRequestFilter {
        private final String companyId;

        FixedTenantFilter(String companyId) {
            this.companyId = companyId;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            TenantContext.set(companyId);
            try {
                chain.doFilter(request, response);
            } finally {
                TenantContext.clear();
            }
        }
    }

    static final class TenantStore implements SystemSettingStore {
        private final Map<String, Map<String, String>> byCompany = new ConcurrentHashMap<>();

        @Override
        public Map<String, String> all() {
            return Map.copyOf(byCompany.computeIfAbsent(TenantContext.require(), c -> new ConcurrentHashMap<>()));
        }

        @Override
        public void put(String key, String value) {
            byCompany.computeIfAbsent(TenantContext.require(), c -> new ConcurrentHashMap<>())
                    .put(key, value == null ? "" : value);
        }
    }
}
