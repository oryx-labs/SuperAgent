package com.superagent.web.account;

import com.superagent.core.error.NotFoundException;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryPortability;
import com.superagent.core.memory.MemoryScope;
import com.superagent.platform.memory.UserMemoryService;
import com.superagent.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Personal memory endpoints: every action is scoped to auth.getName(), and a plain user (no admin) may call them. */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = UserMemoryControllerTest.Cfg.class)
@WebAppConfiguration
@Execution(ExecutionMode.SAME_THREAD)
class UserMemoryControllerTest {

    private static final Instant T = Instant.parse("2026-01-02T03:04:05Z");
    private static final String FILE = """
            {"version":1,"source":{"companyId":"c1","scope":"USER","scopeId":"ada"},"digests":[],
             "facts":[{"category":"偏好","text":"喜欢简洁"}],"summary":"sum"}
            """;

    @Autowired
    WebApplicationContext context;
    @Autowired
    UserMemoryService memory;

    MockMvc mvc;

    private static MemoryFact fact(String id, String user, String category, String text) {
        return new MemoryFact(id, MemoryScope.USER, user, category, text, MemoryFact.Status.ACTIVE, null, 1.0, true,
                user, null, T, T, null, 0);
    }

    @BeforeEach
    void setUp() {
        reset(memory);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void aPlainUserReadsAddsEditsAndDeletesTheirOwnFacts() throws Exception {
        when(memory.facts("ada")).thenReturn(List.of(fact("f1", "ada", "偏好", "喜欢简洁")));
        when(memory.summary("ada")).thenReturn("# 人的记忆\n## 偏好\n- 喜欢简洁");
        when(memory.updatedAt("ada")).thenReturn(T);

        mvc.perform(get("/api/v1/account/memory").with(user("ada").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary").value("# 人的记忆\n## 偏好\n- 喜欢简洁"))
                .andExpect(jsonPath("$.data.facts[0].id").value("f1"))
                .andExpect(jsonPath("$.data.facts[0].text").value("喜欢简洁"));

        mvc.perform(post("/api/v1/account/memory/facts").with(user("ada").roles("USER"))
                        .contentType("application/json").content("{\"category\":\"偏好\",\"text\":\"喜欢简洁\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.facts[0].text").value("喜欢简洁"));
        verify(memory).add("ada", "偏好", "喜欢简洁");

        mvc.perform(patch("/api/v1/account/memory/facts/f1").with(user("ada").roles("USER"))
                        .contentType("application/json").content("{\"category\":\"偏好\",\"text\":\"喜欢言简意赅\"}"))
                .andExpect(status().isOk());
        verify(memory).update("ada", "f1", "偏好", "喜欢言简意赅");

        mvc.perform(delete("/api/v1/account/memory/facts/f1").with(user("ada").roles("USER")))
                .andExpect(status().isOk());
        verify(memory).delete("ada", "f1");
    }

    @Test
    void exportAndImportUseTheSignedInUsersOwnMemory() throws Exception {
        when(memory.exportMemory("ada")).thenReturn(new MemoryPortability.File(1, T,
                new MemoryPortability.Source("c1", "USER", "ada", null), List.of(),
                List.of(new MemoryPortability.Fact("f1", "偏好", "喜欢简洁", null, 1.0, true, "ada", null, T, T,
                        null, 0)), "sum", List.of()));
        when(memory.importMemory(eq("ada"), eq("replace"), any()))
                .thenReturn(new MemoryPortability.Import(1, 0, 0, List.of()));
        when(memory.facts("ada")).thenReturn(List.of());
        when(memory.summary("ada")).thenReturn(null);
        when(memory.updatedAt("ada")).thenReturn(null);

        mvc.perform(get("/api/v1/account/memory/export").with(user("ada").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.source.scope").value("USER"))
                .andExpect(jsonPath("$.data.facts[0].text").value("喜欢简洁"));

        mvc.perform(post("/api/v1/account/memory/import").param("mode", "replace")
                        .with(user("ada").roles("USER")).contentType("application/json").content(FILE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.added").value(1))
                .andExpect(jsonPath("$.data.updated").value(0))
                .andExpect(jsonPath("$.data.skipped").value(0));

        ArgumentCaptor<MemoryPortability.File> sent = ArgumentCaptor.forClass(MemoryPortability.File.class);
        verify(memory).importMemory(eq("ada"), eq("replace"), sent.capture());
        assertEquals("喜欢简洁", sent.getValue().facts().get(0).text());
    }

    @Test
    void anotherUsersFactIsNotFoundAndInvalidInputIsABadRequest() throws Exception {
        when(memory.facts("ada")).thenReturn(List.of());
        doThrow(new NotFoundException("个人记忆里没有这一条")).when(memory).delete("ada", "f2");
        when(memory.add("ada", "偏好", " ")).thenThrow(new IllegalArgumentException("请填写要记下的内容"));

        mvc.perform(delete("/api/v1/account/memory/facts/f2").with(user("ada").roles("USER")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("个人记忆里没有这一条"));
        mvc.perform(post("/api/v1/account/memory/facts").with(user("ada").roles("USER"))
                        .contentType("application/json").content("{\"category\":\"偏好\",\"text\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("请填写要记下的内容"));
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    static class Cfg {

        @Bean
        UserMemoryService userMemoryService() {
            return mock(UserMemoryService.class);
        }

        @Bean
        UserMemoryController userMemoryController(UserMemoryService memory) {
            return new UserMemoryController(memory);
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
