package com.superagent.agent.chat;

import com.superagent.core.chat.AgentType;
import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.ChatSession;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.chat.MessageRole;
import com.superagent.core.chat.SessionStatus;
import com.superagent.core.provider.ModelRouter;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.usage.UsageContext;
import com.superagent.platform.provider.ModelCall;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Next-reply prediction: read-only, cheapest model, 3s budget, deduped per reply, silent on any failure. */
class ChatSuggestServiceTest {

    private static final String USER = "alice";

    private final ChatStore store = mock(ChatStore.class);
    private final ChatService chat = mock(ChatService.class);
    private final ModelCall call = mock(ModelCall.class);
    private final ModelRouter router = mock(ModelRouter.class);
    private final TenantStore settings = new TenantStore();
    private final ChatSuggestPrefs prefs = new ChatSuggestPrefs(settings);
    private final ChatSuggestService service = new ChatSuggestService(store, chat, prefs, call);

    private final ChatSession session = new ChatSession("s1", "发布计划", AgentType.CLAUDE, "as1", "/tmp/ws", "a1",
            SessionStatus.ACTIVE, Instant.now(), Instant.now());

    @BeforeEach
    void setUp() {
        TenantContext.set("co-a");
        prefs.setEnabled(USER, true);
        service.setRouter(router);
        when(store.findSession("s1")).thenReturn(Optional.of(session));
        when(chat.sessionRunning("s1")).thenReturn(false);
        when(store.listMessages("s1")).thenReturn(List.of(
                msg("m1", MessageRole.USER, "帮我写发布计划"),
                msg("m2", MessageRole.ASSISTANT, "发布计划分三步：先冻结，再灰度，最后全量。")));
        when(router.cheapest()).thenReturn(Optional.of(new ModelRouter.ModelChoice("haiku", "claude")));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void predictsWithCheapestModelAndBooksUsageWithoutWritingAnything() {
        when(call.ask(eq("haiku"), anyString(), anyLong(), any())).thenReturn("“好的，请先给我灰度名单。”\n说明：……");

        assertThat(service.suggest("s1", null, USER)).isEqualTo("好的，请先给我灰度名单。");

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<UsageContext> usage = ArgumentCaptor.forClass(UsageContext.class);
        verify(call).ask(eq("haiku"), prompt.capture(), eq(3L), usage.capture());
        assertThat(prompt.getValue()).contains("发布计划").contains("帮我写发布计划").contains("发布计划分三步");
        assertThat(usage.getValue().user()).isEqualTo(USER);
        assertThat(usage.getValue().source()).isEqualTo(UsageContext.SOURCE_CHAT_SUGGEST);
        assertThat(usage.getValue().agentId()).isEqualTo("a1");
        assertThat(usage.getValue().sessionId()).isEqualTo("s1");
        assertThat(usage.getValue().cli()).isEqualTo("claude");
        verify(store, never()).appendMessage(any());
        verify(store, never()).appendEvent(any());
        verify(store, never()).updateMessage(anyString(), anyString(), anyString());
        verify(store, never()).updateSession(any());
    }

    @Test
    void switchedOffMakesNoRequest() {
        prefs.setEnabled(USER, false);

        assertThat(service.suggest("s1", null, USER)).isEmpty();
        verifyNoInteractions(call);
    }

    @Test
    void noSuggestionWhenRunningNoModelNoReplyOrCallFails() {
        when(chat.sessionRunning("s1")).thenReturn(true);
        assertThat(service.suggest("s1", null, USER)).isEmpty();
        verifyNoInteractions(call);

        when(chat.sessionRunning("s1")).thenReturn(false);
        when(router.cheapest()).thenReturn(Optional.empty());
        assertThat(service.suggest("s1", null, USER)).isEmpty();
        verifyNoInteractions(call);

        when(router.cheapest()).thenReturn(Optional.of(new ModelRouter.ModelChoice("haiku", "claude")));
        when(store.listMessages("s1")).thenReturn(List.of(msg("m1", MessageRole.USER, "还没回复")));
        assertThat(service.suggest("s1", null, USER)).isEmpty();
        verifyNoInteractions(call);

        when(store.listMessages("s1")).thenReturn(List.of(msg("m2", MessageRole.ASSISTANT, "回复")));
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenThrow(new IllegalStateException("timeout"));
        assertThat(service.suggest("s1", null, USER)).isEmpty();
    }

    @Test
    void oneRequestPerAssistantReply() {
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("继续");

        assertThat(service.suggest("s1", null, USER)).isEqualTo("继续");
        assertThat(service.suggest("s1", null, USER)).isEmpty();
        verify(call, times(1)).ask(anyString(), anyString(), anyLong(), any());

        when(store.listMessages("s1")).thenReturn(List.of(
                msg("m2", MessageRole.ASSISTANT, "发布计划分三步"),
                msg("m3", MessageRole.USER, "先冻结"),
                msg("m4", MessageRole.ASSISTANT, "已冻结，下一步？")));
        assertThat(service.suggest("s1", null, USER)).isEqualTo("继续");
        verify(call, times(2)).ask(anyString(), anyString(), anyLong(), any());
    }

    @Test
    void clipsTo120CharsAndPassesPrefixIntoPrompt() {
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("好".repeat(200));

        assertThat(service.suggest("s1", "请", USER)).hasSize(120);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(call).ask(anyString(), prompt.capture(), anyLong(), any());
        assertThat(prompt.getValue()).contains("请");
    }

    @Test
    void prefIsOffByDefaultAndIsolatedPerUserAndCompany() {
        TenantContext.run("co-a", () -> {
            assertThat(prefs.enabled("bob")).isFalse();
            prefs.setEnabled("bob", true);
            assertThat(prefs.enabled("bob")).isTrue();
            assertThat(prefs.enabled(USER)).isTrue();
        });
        TenantContext.run("co-b", () -> {
            assertThat(prefs.enabled("bob")).isFalse();
            assertThat(prefs.enabled(USER)).isFalse();
        });
    }

    private static ChatMessage msg(String id, MessageRole role, String content) {
        return new ChatMessage(id, "s1", role, content, Instant.now());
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
