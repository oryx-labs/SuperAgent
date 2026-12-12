package com.superagent.event;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxSettings;
import com.superagent.core.inbox.InboxTodo;
import com.superagent.core.inbox.InboxTodoStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Turns a message that clearly asks for work into a task proposal — a to-do the person can turn into a task, with the
 * source message attached. It never creates the task itself: that stays behind the plan-and-confirm flow. Off by
 * default, one proposal per conversation, and at most a few a day per person, so a chatty group can't flood the page.
 */
@Service
public class AutoTaskRules {

    static final String PREFIX = "可能的任务：";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final InboxTodoStore todos;
    private final EventClusterStore clusters;
    private final EventDecisionStore decisions;
    private com.superagent.core.settings.SystemSettingStore settings; // null: rules are off
    private Supplier<Instant> clock = Instant::now;

    public AutoTaskRules(InboxTodoStore todos, EventClusterStore clusters, EventDecisionStore decisions) {
        this.todos = todos;
        this.clusters = clusters;
        this.decisions = decisions;
    }

    @Autowired(required = false)
    void setSettings(com.superagent.core.settings.SystemSettingStore settings) {
        this.settings = settings;
    }

    void useClock(Supplier<Instant> clock) {
        this.clock = clock;
    }

    /** The proposal saved for this message, or null when the rules don't apply (or are off). */
    public InboxTodo maybePropose(InboxEvent e, EventCluster cluster) {
        if (settings == null || cluster == null || e.priority() == EventPriority.IGNORE) {
            return null;
        }
        var all = settings.all();
        if (InboxSettings.autoTaskMode(all) == null) {
            return null;
        }
        if (e.priority() != EventPriority.P0 && e.priority() != EventPriority.P1) {
            return null;
        }
        String keyword = matchedKeyword(InboxSettings.autoTaskKeywords(all), e.text());
        if (keyword == null) {
            return null;
        }
        if (decisions.byCluster(cluster.id(), 200).stream().anyMatch(d -> "propose".equals(d.action()))) {
            return null; // this conversation already has its proposal
        }
        Instant now = clock.get();
        long today = todos.list(e.owner()).stream()
                .filter(t -> t.title() != null && t.title().startsWith(PREFIX))
                .filter(t -> t.createdAt() != null && !t.createdAt().isBefore(startOfDay(now)))
                .count();
        if (today >= InboxSettings.autoTaskMax(all)) {
            return null;
        }

        InboxTodo todo = new InboxTodo(UUID.randomUUID().toString(), e.owner(),
                PREFIX + clip(e.text(), 120), detail(e), e.senderName(), null, e.id(), e.chatName(),
                InboxTodo.TodoStatus.OPEN, null, now, now);
        todos.save(todo);
        decisions.add(EventDecision.of(cluster.id(), "decide", "propose", 0.6,
                "命中自动提议任务关键词：" + keyword, EventDecision.BY_RULE, now));
        clusters.save(cluster.withState(EventCluster.State.WAITING_HUMAN, now));
        return todo;
    }

    private static String matchedKeyword(List<String> keywords, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return keywords.stream().filter(k -> lower.contains(k.toLowerCase(Locale.ROOT))).findFirst().orElse(null);
    }

    private static String detail(InboxEvent e) {
        StringBuilder out = new StringBuilder();
        if (e.chatName() != null && !e.chatName().isBlank()) {
            out.append("来自「").append(e.chatName()).append("」");
            if (e.senderName() != null && !e.senderName().isBlank()) {
                out.append("，").append(e.senderName());
            }
            out.append("：\n");
        }
        out.append(e.text() == null ? "" : e.text());
        out.append("\n\n确认后可以转成任务。");
        return out.toString();
    }

    private static Instant startOfDay(Instant now) {
        return LocalDate.ofInstant(now, ZONE).atStartOfDay(ZONE).toInstant();
    }

    private static String clip(String s, int max) {
        String one = s == null ? "" : s.replace('\n', ' ').strip();
        return one.length() <= max ? one : one.substring(0, max) + "…";
    }
}
