package com.superagent.web.memory;

import com.superagent.agent.AgentForbiddenException;
import com.superagent.agent.AgentService;
import com.superagent.api.memory.MemoryExportDto;
import com.superagent.core.memory.MemoryPortability;
import com.superagent.platform.memory.CompanyMemoryService;
import com.superagent.web.GlobalExceptionHandler;
import com.superagent.web.agent.AgentMemoryController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The memory export/import endpoints: envelope, owner/admin guards, and a 400 that says why nothing was written. */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = MemoryPortabilityControllerTest.Cfg.class)
@WebAppConfiguration
@Execution(ExecutionMode.SAME_THREAD)
class MemoryPortabilityControllerTest {

    private static final String FILE = """
            {"version":1,"source":{"companyId":"c-src","scope":"AGENT","scopeId":"a-src","agentName":"Writer"},
             "digests":[],"facts":[{"category":"偏好","text":"用中文回复","sourceRef":"chat:gone",
             "confidence":0.9,"pinned":true}],"summary":"sum"}
            """;

    @Autowired
    WebApplicationContext context;
    @Autowired
    AgentService agents;
    @Autowired
    CompanyMemoryService company;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(agents, company);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void agentMemoryExportsAndImportsThroughTheController() throws Exception {
        when(agents.exportMemory("a1", "ada")).thenReturn(new MemoryExportDto(1, Instant.parse("2026-01-02T03:04:05Z"),
                new MemoryExportDto.Source("c1", "AGENT", "a1", "Writer"), List.of(),
                List.of(new MemoryExportDto.Fact("f1", "偏好", "用中文回复", null, 0.9, true, "ada", "ada",
                        null, null, null, 0)),
                "sum", List.of()));
        when(agents.importMemory(eq("a1"), eq("ada"), any(), any()))
                .thenReturn(new MemoryExportDto.ImportResult(1, 0, 0, List.of("chat:gone")));

        mvc.perform(get("/api/v1/agents/a1/memory/export").with(user("ada")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.facts[0].text").value("用中文回复"));

        mvc.perform(post("/api/v1/agents/a1/memory/import").param("mode", "replace")
                        .with(user("ada")).contentType("application/json").content(FILE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.added").value(1))
                .andExpect(jsonPath("$.data.unresolvedRefs[0]").value("chat:gone"));

        ArgumentCaptor<MemoryExportDto> sent = ArgumentCaptor.forClass(MemoryExportDto.class);
        verify(agents).importMemory(eq("a1"), eq("ada"), eq("replace"), sent.capture());
        assertEquals("用中文回复", sent.getValue().facts().get(0).text());

        mvc.perform(post("/api/v1/agents/a1/memory/import").with(user("ada"))
                        .contentType("application/json").content(FILE))
                .andExpect(status().isOk());
        verify(agents).importMemory(eq("a1"), eq("ada"), eq("merge"), any());
    }

    @Test
    void onlyTheOwnerCanExportOrImportAgentMemory() throws Exception {
        when(agents.exportMemory("a1", "bob")).thenThrow(new AgentForbiddenException("只有 Agent 的所有者可以导出记忆"));
        when(agents.importMemory(eq("a1"), eq("bob"), any(), any()))
                .thenThrow(new AgentForbiddenException("只有 Agent 的所有者可以导入记忆"));

        mvc.perform(get("/api/v1/agents/a1/memory/export").with(user("bob").roles("USER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("只有 Agent 的所有者可以导出记忆"));
        mvc.perform(post("/api/v1/agents/a1/memory/import").param("mode", "merge")
                        .with(user("bob").roles("USER")).contentType("application/json").content(FILE))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("只有 Agent 的所有者可以导入记忆"));
    }

    @Test
    void onlyAdministratorsCanExportOrImportCompanyMemory() throws Exception {
        when(company.exportMemory("ada")).thenReturn(new MemoryPortability.File(1, Instant.parse("2026-01-02T03:04:05Z"),
                new MemoryPortability.Source("c1", "COMPANY", "c1", null), List.of(), List.of(), "sum", List.of()));
        when(company.importMemory(eq("ada"), eq("merge"), any())).thenReturn(new MemoryPortability.Import(1, 0, 0, List.of()));

        mvc.perform(get("/api/v1/company/memory/export").with(user("bob").roles("USER")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/company/memory/import").param("mode", "merge")
                        .with(user("bob").roles("USER")).contentType("application/json").content(FILE))
                .andExpect(status().isForbidden());
        verify(company, never()).exportMemory("bob");
        verify(company, never()).importMemory(eq("bob"), any(), any());

        mvc.perform(get("/api/v1/company/memory/export").with(user("ada").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.source.scope").value("COMPANY"));
        mvc.perform(post("/api/v1/company/memory/import").param("mode", "merge")
                        .with(user("ada").roles("ADMIN")).contentType("application/json").content(FILE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.added").value(1));
    }

    @Test
    void anInvalidFileIsRejectedWith400AndWritesNothing() throws Exception {
        when(agents.importMemory(eq("a1"), eq("ada"), any(), any()))
                .thenThrow(new IllegalArgumentException("记忆文件版本不受支持（2），当前只支持版本 1"));
        when(company.importMemory(eq("ada"), any(), any()))
                .thenThrow(new IllegalArgumentException("记忆文件版本不受支持（2），当前只支持版本 1"));

        mvc.perform(post("/api/v1/agents/a1/memory/import").with(user("ada"))
                        .contentType("application/json").content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("不是合法的 JSON")));
        verify(agents, never()).importMemory(eq("a1"), eq("ada"), any(), any());

        mvc.perform(post("/api/v1/agents/a1/memory/import").param("mode", "replace").with(user("ada"))
                        .contentType("application/json").content("{\"version\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("记忆文件版本不受支持（2），当前只支持版本 1"));
        mvc.perform(post("/api/v1/company/memory/import").param("mode", "merge").with(user("ada").roles("ADMIN"))
                        .contentType("application/json").content("{\"version\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("记忆文件版本不受支持（2），当前只支持版本 1"));
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    static class Cfg {

        @Bean
        AgentService agents() {
            return mock(AgentService.class);
        }

        @Bean
        CompanyMemoryService company() {
            return mock(CompanyMemoryService.class);
        }

        @Bean
        AgentMemoryController agentMemoryController(AgentService agents) {
            return new AgentMemoryController(agents);
        }

        @Bean
        CompanyMemoryController companyMemoryController(CompanyMemoryService company) {
            return new CompanyMemoryController(company);
        }

        @Bean
        GlobalExceptionHandler globalExceptionHandler() {
            return new GlobalExceptionHandler();
        }

        @Bean
        SecurityFilterChain chain(HttpSecurity http) throws Exception {
            http.csrf(AbstractHttpConfigurer::disable)
                    .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
            return http.build();
        }
    }
}
