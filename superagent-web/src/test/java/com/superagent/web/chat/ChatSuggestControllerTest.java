package com.superagent.web.chat;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.agent.chat.ChatService;
import com.superagent.agent.chat.ChatSuggestPrefs;
import com.superagent.agent.chat.ChatSuggestService;
import com.superagent.agent.chat.SessionNotFoundException;
import com.superagent.api.ApiPaths;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.runtime.attachment.ImageAttachmentStore;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code /api/v1/chat/suggest}: access check first, empty answer on none, per-user switch isolated per company. */
class ChatSuggestControllerTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final ChatService chat = mock(ChatService.class);
    private final ChatSuggestService suggest = mock(ChatSuggestService.class);
    private final ImageAttachmentStore images = mock(ImageAttachmentStore.class);
    private final TenantStore settings = new TenantStore();
    private final ChatSuggestPrefs prefs = new ChatSuggestPrefs(settings);
    private final ChatController controller = new ChatController(chat, images, suggest, prefs);

    private MockMvc mvc(String company) {
        return MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .addFilters(new FixedTenantFilter(company))
                .build();
    }

    @Test
    void suggestRequiresAccessAndReturnsSuggestion() throws Exception {
        when(suggest.suggest("s1", "请", "ada")).thenReturn("继续");

        mvc("co-a").perform(post(ApiPaths.CHAT_SUGGEST)
                        .principal(new UsernamePasswordAuthenticationToken("ada", null))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"s1\",\"prefix\":\" 请 \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suggestion").value("继续"));
        verify(chat).requireAccess("s1", "ada");
        verify(suggest).suggest("s1", "请", "ada");
    }

    @Test
    void emptySuggestionIsEmptyString() throws Exception {
        when(suggest.suggest("s1", null, "ada")).thenReturn(null);

        mvc("co-a").perform(post(ApiPaths.CHAT_SUGGEST)
                        .principal(new UsernamePasswordAuthenticationToken("ada", null))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"s1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suggestion").value(""));
    }

    @Test
    void noAccessStopsBeforePrediction() {
        doThrow(new SessionNotFoundException("s1")).when(chat).requireAccess("s1", "ada");

        assertThatThrownBy(() -> controller.suggest(
                new com.superagent.api.chat.ChatSuggestRequest("s1", null),
                new UsernamePasswordAuthenticationToken("ada", null)))
                .isInstanceOf(SessionNotFoundException.class);
        verifyNoInteractions(suggest);
    }

    @Test
    void switchIsOffByDefaultAndSavedPerUserAndCompany() throws Exception {
        var ada = new UsernamePasswordAuthenticationToken("ada", null);
        var bob = new UsernamePasswordAuthenticationToken("bob", null);

        mvc("co-a").perform(get(ApiPaths.CHAT_SUGGEST + "/enabled").principal(ada))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
        mvc("co-a").perform(put(ApiPaths.CHAT_SUGGEST + "/enabled").principal(ada)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true));
        mvc("co-a").perform(get(ApiPaths.CHAT_SUGGEST + "/enabled").principal(ada))
                .andExpect(jsonPath("$.data.enabled").value(true));
        mvc("co-a").perform(get(ApiPaths.CHAT_SUGGEST + "/enabled").principal(bob))
                .andExpect(jsonPath("$.data.enabled").value(false));
        mvc("co-b").perform(get(ApiPaths.CHAT_SUGGEST + "/enabled").principal(ada))
                .andExpect(jsonPath("$.data.enabled").value(false));
    }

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
