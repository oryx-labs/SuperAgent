package com.superagent.cost.analytics;

import com.superagent.api.analytics.AnalyticsDto;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.automation.Automation;
import com.superagent.core.automation.AutomationStore;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.usage.UsageGroup;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.cost.usage.TokenUsageService;
import com.superagent.platform.settings.SettingsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Platform-wide figures for the admin overview page. Money comes from the usage ledger ({@link TokenUsageService}),
 * not from each task's own spend, so chats, SuperAgent and system runs count too; days are cut in the company's
 * reporting time zone.
 */
@Service
public class AnalyticsService {

    private static final int ACTIVE_DAYS = 7;

    private final UserStore users;
    private final AgentStore agents;
    private final AutomationStore automations;
    private final TaskStore tasks;
    private final TokenUsageService usage;
    private ProjectStore projectStore;
    private SettingsService settings;

    public AnalyticsService(UserStore users, AgentStore agents, AutomationStore automations, TaskStore tasks,
                            TokenUsageService usage) {
        this.users = users;
        this.agents = agents;
        this.automations = automations;
        this.tasks = tasks;
        this.usage = usage;
    }

    @Autowired(required = false)
    void setProjectStore(ProjectStore projectStore) {
        this.projectStore = projectStore;
    }

    @Autowired(required = false)
    void setSettings(SettingsService settings) {
        this.settings = settings;
    }

    public AnalyticsDto overview(int days) {
        ZoneId zone = settings == null ? ZoneId.systemDefault() : settings.reportingZone(null);
        return overview(days, zone);
    }

    public AnalyticsDto overview(int days, ZoneId zone) {
        int span = Math.max(1, Math.min(days, 366));
        Instant now = Instant.now();
        List<User> allUsers = users.listUsers();
        List<Automation> allAutomations = automations.list();
        List<Task> live = tasks.listTasks().stream().filter(t -> t.status() != TaskStatus.DELETED).toList();

        Instant activeSince = now.minus(Duration.ofDays(ACTIVE_DAYS));
        int active = (int) live.stream().filter(t -> t.createdAt().isAfter(activeSince))
                .map(Task::createdBy).filter(Objects::nonNull).distinct().count();
        int done = (int) live.stream().filter(t -> t.status() == TaskStatus.DONE).count();
        int failed = (int) live.stream().filter(t -> t.status() == TaskStatus.ERROR).count();

        Map<LocalDate, int[]> byDay = new LinkedHashMap<>();
        LocalDate today = LocalDate.now(zone);
        for (int i = span - 1; i >= 0; i--) {
            byDay.put(today.minusDays(i), new int[3]);
        }
        for (Task t : live) {
            int[] created = byDay.get(LocalDate.ofInstant(t.createdAt(), zone));
            if (created != null) {
                created[0]++;
            }
            if (t.finishedAt() != null && (t.status() == TaskStatus.DONE || t.status() == TaskStatus.ERROR)) {
                int[] finished = byDay.get(LocalDate.ofInstant(t.finishedAt(), zone));
                if (finished != null) {
                    finished[t.status() == TaskStatus.DONE ? 1 : 2]++;
                }
            }
        }
        List<AnalyticsDto.Day> daily = new ArrayList<>();
        byDay.forEach((d, c) -> daily.add(new AnalyticsDto.Day(d, c[0], c[1], c[2])));

        Instant from = today.minusDays(span - 1L).atStartOfDay(zone).toInstant();
        Instant to = now.plusSeconds(60);
        BigDecimal spend = money(usage.spendBetween(from, to));
        List<AnalyticsDto.ModelUsage> models = usage.breakdown(from, to, zone, UsageGroup.MODEL).stream()
                .map(t -> new AnalyticsDto.ModelUsage(t.key().isEmpty() ? null : t.key(), t.runs(),
                        money(t.costUsd())))
                .sorted(Comparator.comparing(AnalyticsDto.ModelUsage::spend).reversed())
                .toList();
        Map<String, String> names = new java.util.HashMap<>();
        if (projectStore != null) {
            projectStore.list().forEach(p -> names.put(p.id(), p.name()));
        }
        List<AnalyticsDto.ProjectUsage> projectRows = usage.breakdown(from, to, zone, UsageGroup.PROJECT).stream()
                .map(t -> {
                    String id = t.key().isEmpty() ? null : t.key();
                    return new AnalyticsDto.ProjectUsage(id, id == null ? null : names.getOrDefault(id, id), t.runs(),
                            money(t.costUsd()));
                })
                .sorted(Comparator.comparing(AnalyticsDto.ProjectUsage::spend).reversed())
                .toList();
        return new AnalyticsDto(allUsers.size(), (int) allUsers.stream().filter(User::enabled).count(), active,
                ACTIVE_DAYS, (int) agents.list().stream().filter(a -> a.status() != AgentStatus.DELETED).count(),
                allAutomations.size(), (int) allAutomations.stream().filter(Automation::enabled).count(),
                live.size(), done, failed, done + failed == 0 ? null : (double) done / (done + failed), spend,
                daily, models, projectRows);
    }

    private static BigDecimal money(Double usd) {
        return BigDecimal.valueOf(usd == null ? 0 : usd);
    }
}
