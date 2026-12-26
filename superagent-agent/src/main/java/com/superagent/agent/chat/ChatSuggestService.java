package com.superagent.agent.chat;

import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.ChatSession;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.chat.MessageRole;
import com.superagent.core.provider.ModelRouter;
import com.superagent.core.usage.UsageContext;
import com.superagent.platform.provider.ModelCall;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Predicts the user's next message after the latest assistant reply, for the composer's ghost text. Read-only: the
 * prediction is never stored, and any failure (no model, timeout, busy session) yields no suggestion.
 */
@Component
public class ChatSuggestService {

    private static final Logger log = LoggerFactory.getLogger(ChatSuggestService.class);
    static final int MAX_CHARS = 120;
    static final long TIMEOUT_SECONDS = 3;
    private static final Duration DEDUP_WINDOW = Duration.ofSeconds(30);
    private static final int MAX_DEDUP_ENTRIES = 512;
    private static final int CONTEXT_MESSAGES = 6;
    private static final int CONTEXT_CHARS = 800;

    private final ChatStore store;
    private final ChatService chat;
    private final ChatSuggestPrefs prefs;
    private final ModelCall call;
    private final Map<String, Long> requested = new ConcurrentHashMap<>();
    private ModelRouter router;

    public ChatSuggestService(ChatStore store, ChatService chat, ChatSuggestPrefs prefs, ModelCall call) {
        this.store = store;
        this.chat = chat;
        this.prefs = prefs;
        this.call = call;
    }

    @Autowired(required = false)
    void setRouter(ModelRouter router) {
        this.router = router;
    }

    /** The predicted next reply (at most 120 characters), or "" when there is none. */
    public String suggest(String sessionId, String prefix, String user) {
        if (sessionId == null || sessionId.isBlank() || user == null || user.isBlank()) {
            return "";
        }
        if (!prefs.enabled(user)) {
            return "";
        }
        ChatSession session = store.findSession(sessionId).orElse(null);
        if (session == null || chat.sessionRunning(sessionId)) {
            return "";
        }
        List<ChatMessage> messages = store.listMessages(sessionId);
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        ChatMessage last = messages.get(messages.size() - 1);
        if (last.role() != MessageRole.ASSISTANT) {
            return "";
        }
        if (router == null) {
            return "";
        }
        Optional<ModelRouter.ModelChoice> choice = router.cheapest();
        if (choice.isEmpty()) {
            return "";
        }
        if (!firstRequest(sessionId, last.id())) {
            return "";
        }
        String answer;
        try {
            answer = call.ask(choice.get().model(), prompt(session, messages, prefix), TIMEOUT_SECONDS,
                    new UsageContext(user, UsageContext.SOURCE_CHAT_SUGGEST, session.agentId(), null, sessionId,
                            choice.get().cli()));
        } catch (RuntimeException e) {
            log.debug("chat suggest failed: {}", e.getMessage());
            return "";
        }
        return clean(answer);
    }

    /** At most one prediction per assistant reply within a short window (duplicate triggers don't pay twice). */
    private boolean firstRequest(String sessionId, String lastId) {
        long now = System.currentTimeMillis();
        String key = sessionId + ":" + (lastId == null ? "" : lastId);
        boolean[] first = {false};
        requested.compute(key, (k, at) -> {
            if (at != null && now - at < DEDUP_WINDOW.toMillis()) {
                return at;
            }
            first[0] = true;
            return now;
        });
        if (requested.size() > MAX_DEDUP_ENTRIES) {
            requested.entrySet().removeIf(e -> now - e.getValue() >= DEDUP_WINDOW.toMillis());
        }
        return first[0];
    }

    private static String prompt(ChatSession session, List<ChatMessage> messages, String prefix) {
        List<String> lines = new ArrayList<>();
        int from = Math.max(0, messages.size() - CONTEXT_MESSAGES);
        for (ChatMessage m : messages.subList(from, messages.size())) {
            String who = m.role() == MessageRole.USER ? "用户" : "助手";
            lines.add(who + "：" + clip(m.content(), CONTEXT_CHARS));
        }
        String sample = String.join("\n", lines);
        String language = hasCjk(sample) ? "中文" : "English";
        return """
                你在帮一位用户续写聊天框里的「下一条消息」：根据最近的对话，预测用户接下来最可能发送的一句话。

                %s%s

                用户输入框里已经打了：%s

                要求：
                1. 只输出用户下一条消息的文本本身，不要解释、不要引号、不要角色前缀。
                2. 不超过 120 个字符，一句话为主。
                3. 输出语言：%s（与最近对话一致）。
                4. 如果输入框里已经有开头，预测文本必须从这个开头接着写（包含该开头）。
                5. 不要编造对话里没有的事实。
                """.formatted(session.title() == null || session.title().isBlank() ? "" : "会话标题：" + session.title() + "\n",
                sample, prefix == null || prefix.isBlank() ? "（空）" : prefix, language);
    }

    private static boolean hasCjk(String s) {
        return s != null && s.codePoints().anyMatch(cp -> cp >= 0x4E00 && cp <= 0x9FFF);
    }

    private static String clip(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    static String clean(String answer) {
        if (answer == null) {
            return "";
        }
        String s = answer.strip();
        for (String line : s.split("\\R")) {
            if (!line.isBlank()) {
                s = line.strip();
                break;
            }
        }
        s = s.replaceAll("^(用户|User)\\s*[:：]\\s*", "");
        s = s.replaceAll("^[-*•]\\s+", "");
        s = stripQuotes(s);
        if (s.codePointCount(0, s.length()) > MAX_CHARS) {
            s = s.substring(0, s.offsetByCodePoints(0, MAX_CHARS));
        }
        return s.strip();
    }

    private static String stripQuotes(String s) {
        if (s.length() < 2) {
            return s;
        }
        char first = s.charAt(0);
        char last = s.charAt(s.length() - 1);
        boolean wrapped = (first == '"' && last == '"') || (first == '\'' && last == '\'')
                || (first == '“' && last == '”') || (first == '「' && last == '」');
        return wrapped ? s.substring(1, s.length() - 1).strip() : s;
    }
}
