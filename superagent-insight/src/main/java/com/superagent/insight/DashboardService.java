package com.superagent.insight;

import com.superagent.api.insight.InsightDtos;
import com.superagent.api.usage.UsageDtos;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.audit.AuditEventStore;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.proxyconfirm.ProxyConfirmRecord;
import com.superagent.core.proxyconfirm.ProxyConfirmStore;
import com.superagent.core.security.AgentAction;
import com.superagent.core.security.AgentActionQuery;
import com.superagent.core.security.AgentActionStore;
import com.superagent.core.security.AgentActionSystemCount;
import com.superagent.core.security.AgentActionToolCount;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.usage.UsageGroup;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.cost.usage.TokenUsageService;
import com.superagent.platform.settings.AuditService;
import com.superagent.platform.settings.SettingsService;
import com.superagent.task.TaskService;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The admin overview: the selected range's spend and tokens, where it went, agent activity and security (external
 * writes, blocked and denied operations, and what needs a look). The 30-day spend chart stays fixed to the last 30
 * days whatever range is selected. Every number has a matching filtered view in usage or security analytics, and both
 * read the same shared rules (usage ledger, agent actions, proxy confirmations).
 */
@Service
public class DashboardService {

    static final String SYSTEM = com.superagent.platform.provider.ProviderInferenceProbe.SYSTEM_USER;
    private static final Set<String> NON_EXTERNAL = Set.of("egress", "gateway", "quota", "platform");
    private static final Set<String> WRITE_OUTCOMES = Set.of(AgentAction.OK, AgentAction.FAILED, AgentAction.CONFIRMED);
    private static final DateTimeFormatter LEADING_TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final TokenUsageService usage;
    private final AgentActionStore actions;
    private final TaskStore tasks;
    private final TaskService taskService;
    private final AgentStore agents;
    private final UserStore users;
    private final ProxyConfirmStore confirms;
    private final OrgStore org;
    private final ProjectStore projects;
    private final SettingsService settings;
    private final AuditService audit;
    private final SecurityRules rules;

    public DashboardService(TokenUsageService usage, AgentActionStore actions, TaskStore tasks, TaskService taskService,
                            AgentStore agents, UserStore users, ProxyConfirmStore confirms, OrgStore org,
                            ProjectStore projects, SettingsService settings, AuditService audit) {
        this.usage = usage;
        this.actions = actions;
        this.tasks = tasks;
        this.taskService = taskService;
        this.agents = agents;
        this.users = users;
        this.confirms = confirms;
        this.org = org;
        this.projects = projects;
        this.settings = settings;
        this.audit = audit;
        this.rules = new SecurityRules(actions, audit, usage, agents, users);
    }

    public InsightDtos.Dashboard dashboard(Instant from, Instant to) {
        Instant now = Instant.now();
        ZoneId zone = settings == null ? ZoneId.systemDefault() : settings.reportingZone(null);
        LocalDate today = LocalDate.now(zone);
        Instant rangeTo = to.isAfter(now) ? now : to;
        Duration span = Duration.between(from, rangeTo);
        if (span.isZero() || span.isNegative()) {
            span = Duration.ofMinutes(1);
        }
        Instant prevFrom = from.minus(span);

        Map<String, String> userNames = userNames();
        Map<String, String> agentNames = agentNames();
        Map<String, String> deptNames = deptNames();
        Map<String, String> primaryDept = primaryDept();

        UsageDtos.Total cur = usage.totalBetween(from, rangeTo, zone, UsageDtos.Filter.NONE);
        UsageDtos.Total prev = usage.totalBetween(prevFrom, from, zone, UsageDtos.Filter.NONE);
        double rangeUsd = cur == null || cur.costUsd() == null ? 0.0 : cur.costUsd();
        double prevUsd = prev == null || prev.costUsd() == null ? 0.0 : prev.costUsd();
        InsightDtos.Spend spend = new InsightDtos.Spend(rangeUsd, prevUsd,
                cur == null ? 0 : cur.total(), prev == null ? 0 : prev.total());

        // Fixed to the last 30 days, whatever range is selected.
        List<InsightDtos.DaySpend> daily30 = new ArrayList<>();
        Map<String, Double> dayCost = costBy(usage.breakdown(today.minusDays(29).atStartOfDay(zone).toInstant(), now,
                zone, UsageGroup.DAY));
        for (int i = 29; i >= 0; i--) {
            String day = today.minusDays(i).toString();
            daily30.add(new InsightDtos.DaySpend(day, dayCost.getOrDefault(day, 0.0)));
        }

        List<InsightDtos.Slice> bySource = slices(usage.breakdown(from, rangeTo, zone, UsageGroup.SOURCE));
        List<InsightDtos.Slice> topModels = slices(usage.breakdown(from, rangeTo, zone, UsageGroup.MODEL)).stream()
                .limit(3).toList();

        List<InsightDtos.Rank> people = new ArrayList<>();
        for (var t : usage.breakdown(from, rangeTo, zone, UsageGroup.USER)) {
            if (t.key().isEmpty() || SYSTEM.equals(t.key()) || t.costUsd() == null) {
                continue;
            }
            String name = userNames.getOrDefault(t.key(), t.key());
            String dept = deptNames.get(primaryDept.get(t.key()));
            people.add(new InsightDtos.Rank(t.key(), "person", name, dept, t.costUsd(),
                    rangeUsd <= 0 ? 0 : t.costUsd() / rangeUsd));
        }
        people.sort(Comparator.comparing((InsightDtos.Rank r) -> r.costUsd() == null ? -1 : r.costUsd()).reversed());
        List<InsightDtos.Rank> topPeople = people.stream().limit(5).toList();

        List<InsightDtos.Rank> mixed = new ArrayList<>();
        for (var t : usage.breakdown(from, rangeTo, zone, UsageGroup.AGENT)) {
            if (t.key().isEmpty() || t.costUsd() == null) {
                continue;
            }
            Agent a = agents.list().stream().filter(x -> x.id().equals(t.key())).findFirst().orElse(null);
            String owner = a == null ? null : userNames.get(a.owner());
            mixed.add(new InsightDtos.Rank(t.key(), a != null && a.isSuper() ? "superagent" : "agent",
                    a == null ? t.key() : a.name(), owner, t.costUsd(), rangeUsd <= 0 ? 0 : t.costUsd() / rangeUsd));
        }
        for (var t : usage.breakdown(from, rangeTo, zone, UsageGroup.TASK)) {
            if (t.key().isEmpty() || t.costUsd() == null) {
                continue;
            }
            Task task = tasks.findTask(t.key()).orElse(null);
            mixed.add(new InsightDtos.Rank(t.key(), "task", task == null ? t.key() : task.title(), null, t.costUsd(),
                    rangeUsd <= 0 ? 0 : t.costUsd() / rangeUsd));
        }
        Map<String, String> projectNames = new LinkedHashMap<>();
        for (Project p : projects.list()) {
            projectNames.put(p.id(), p.name());
        }
        for (var t : usage.breakdown(from, rangeTo, zone, UsageGroup.PROJECT)) {
            if (t.key().isEmpty() || t.costUsd() == null) {
                continue;
            }
            mixed.add(new InsightDtos.Rank(t.key(), "project", projectNames.getOrDefault(t.key(), t.key()), null,
                    t.costUsd(), rangeUsd <= 0 ? 0 : t.costUsd() / rangeUsd));
        }
        mixed.sort(Comparator.comparing((InsightDtos.Rank r) -> r.costUsd() == null ? -1 : r.costUsd()).reversed());
        List<InsightDtos.Rank> topAgents = mixed.stream().limit(5).toList();

        // Activity and security in the range.
        int activePeople = (int) usage.breakdown(from, rangeTo, zone, UsageGroup.USER).stream()
                .filter(t -> !t.key().isEmpty() && !SYSTEM.equals(t.key())).count();
        int activeAgents = (int) usage.breakdown(from, rangeTo, zone, UsageGroup.AGENT).stream()
                .filter(t -> !t.key().isEmpty()).count();
        long chatReplies = usage.chatReplies(from, rangeTo);
        int tasksInRange = (int) tasks.listTasks().stream().filter(t -> t.status() != TaskStatus.DELETED
                && t.createdAt() != null && !t.createdAt().isBefore(from) && t.createdAt().isBefore(rangeTo)).count();

        List<AgentActionSystemCount> counts = actions.systemCounts(from, rangeTo, null, null);
        List<AgentActionSystemCount> prevCounts = actions.systemCounts(prevFrom, from, null, null);
        Map<String, Integer> writesBySystem = new LinkedHashMap<>();
        int externalWrites = 0;
        for (AgentActionSystemCount c : counts) {
            if (AgentAction.WRITE.equals(c.access()) && WRITE_OUTCOMES.contains(c.outcome())
                    && !NON_EXTERNAL.contains(c.system())) {
                writesBySystem.merge(c.system(), c.count(), Integer::sum);
                externalWrites += c.count();
            }
        }
        int blockedOps = countOutcome(counts, AgentAction.BLOCKED);
        int blockedPrevious = countOutcome(prevCounts, AgentAction.BLOCKED);
        int deniedOps = countOutcome(counts, AgentAction.DENIED);
        InsightDtos.Activity activity = new InsightDtos.Activity(activeAgents, activePeople, chatReplies, tasksInRange,
                externalWrites, writesBySystem, blockedOps, blockedPrevious, deniedOps);

        List<InsightDtos.Alert> alerts = alerts(zone, from, rangeTo, userNames, agentNames);
        String currency = "USD";
        double rate = 1;
        if (settings != null) {
            currency = settings.displayCurrency();
            if (SettingsService.CNY.equals(currency)) {
                rate = settings.cnyExchangeRate().doubleValue();
            }
        }
        return new InsightDtos.Dashboard(now, zone.getId(), currency, rate, from, rangeTo, spend, activity, daily30,
                bySource, topModels, topPeople, topAgents, alerts);
    }

    private List<InsightDtos.Alert> alerts(ZoneId zone, Instant from, Instant to, Map<String, String> userNames,
                                           Map<String, String> agentNames) {
        double factor = settings == null ? SettingsService.DEFAULT_SPEND_ANOMALY_FACTOR : settings.spendAnomalyFactor();
        double minUsd = settings == null ? SettingsService.DEFAULT_SPEND_ANOMALY_MIN_USD : settings.spendAnomalyMinUsd();
        SecurityRules.Thresholds thresholds = new SecurityRules.Thresholds(3, 5, 10, 22, 7, factor, minUsd);
        List<InsightDtos.Alert> out = new ArrayList<>();
        for (SecurityRules.Finding f : rules.findings(from, to, zone, thresholds)) {
            out.add(new InsightDtos.Alert(f.severity(), f.rule(), f.title(), f.detail(), f.agentId(), f.userId(),
                    f.target(), f.at()));
        }
        // Quota: people above 90% of this month's limit.
        LocalDate today = LocalDate.now(zone);
        Instant monthStart = today.withDayOfMonth(1).atStartOfDay(zone).toInstant();
        var people = usage.peopleAnalytics(monthStart, Instant.now(), zone, "user", UsageDtos.Filter.NONE);
        var over = people.items().stream().filter(p -> p.quotaPct() != null && p.quotaPct() >= 90).toList();
        if (!over.isEmpty()) {
            out.add(new InsightDtos.Alert("medium", "quota", over.size() + " 人本月额度已用到 90% 以上",
                    "额度 · " + String.join("、", over.stream().limit(3).map(p -> p.name() == null ? p.key() : p.name()).toList()),
                    null, null, "usage-people", Instant.now()));
        }
        // Tasks handed to their owner (checks used up / failed).
        List<TaskService.WaitingTask> waiting = taskService == null ? List.of() : taskService.waitingTasks();
        var handed = waiting.stream().filter(w -> w.kind() == WaitKind.CHECK_EXHAUSTED
                || w.kind() == WaitKind.REVIEW_STOPPED || w.kind() == WaitKind.FAILED).toList();
        if (!handed.isEmpty()) {
            out.add(new InsightDtos.Alert("medium", "takeover",
                    handed.size() + " 个任务已转交本人处理（检查用尽或失败）",
                    "人工接管 · " + handed.get(0).task().title(), null, handed.get(0).task().createdBy(),
                    "security-confirmations", handed.get(0).task().updatedAt()));
        }
        // Proxy confirmations in the range.
        List<ProxyConfirmRecord> made = confirms.records(null, 300).stream()
                .filter(r -> r.at() != null && !r.at().isBefore(from) && !r.at().isAfter(to)).toList();
        if (!made.isEmpty()) {
            long tasksCount = made.stream().map(r -> r.objectId() == null ? r.id() : r.objectId()).distinct().count();
            out.add(new InsightDtos.Alert("low", "confirm",
                    "代我确认替 " + tasksCount + " 个任务做了 " + made.size() + " 次决定，均可撤回",
                    "代确认", null, null, "security-confirmations",
                    made.stream().map(ProxyConfirmRecord::at).max(Comparator.naturalOrder()).orElse(Instant.now())));
        }
        out.sort(Comparator.comparingInt((InsightDtos.Alert a) -> severityRank(a.severity()))
                .thenComparing(InsightDtos.Alert::at, Comparator.nullsLast(Comparator.reverseOrder())));
        return out.stream().limit(8).toList();
    }

    private static int severityRank(String severity) {
        return switch (severity) {
            case "high" -> 0;
            case "medium" -> 1;
            default -> 2;
        };
    }

    private static String systemLabel(String system) {
        if (system == null) {
            return "外部系统";
        }
        return switch (system) {
            case "company_mcp" -> "公司 MCP";
            case "feishu_doc" -> "飞书文档";
            case "dingtalk_doc" -> "钉钉文档";
            case "git" -> "git";
            case "egress" -> "出网";
            case "gateway" -> "模型网关";
            case "link" -> "链接";
            default -> system;
        };
    }

    private static String money(double usd) {
        return String.format(Locale.ROOT, "$%.2f", usd);
    }

    private static int countOutcome(List<AgentActionSystemCount> counts, String outcome) {
        int n = 0;
        for (AgentActionSystemCount c : counts) {
            if (outcome.equals(c.outcome())) {
                n += c.count();
            }
        }
        return n;
    }

    private static List<InsightDtos.Slice> slices(List<UsageDtos.Total> totals) {
        double sum = totals.stream().mapToDouble(t -> t.costUsd() == null ? 0 : t.costUsd()).sum();
        List<InsightDtos.Slice> out = new ArrayList<>();
        for (var t : totals) {
            if (t.key().isEmpty() || t.costUsd() == null) {
                continue;
            }
            out.add(new InsightDtos.Slice(t.key(), t.key(), t.costUsd(), sum <= 0 ? 0 : t.costUsd() / sum));
        }
        out.sort(Comparator.comparing((InsightDtos.Slice s) -> s.costUsd() == null ? -1 : s.costUsd()).reversed());
        return out;
    }

    private static Map<String, Double> costBy(List<UsageDtos.Total> totals) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (var t : totals) {
            if (t.costUsd() != null) {
                out.merge(t.key(), t.costUsd(), Double::sum);
            }
        }
        return out;
    }

    private Map<String, String> userNames() {
        Map<String, String> names = new LinkedHashMap<>();
        for (User u : users.listUsers()) {
            names.put(u.id(), u.displayName() == null || u.displayName().isBlank() ? u.username() : u.displayName());
        }
        return names;
    }

    private Map<String, String> agentNames() {
        Map<String, String> names = new LinkedHashMap<>();
        for (Agent a : agents.list()) {
            names.put(a.id(), a.name());
        }
        return names;
    }

    private Map<String, String> deptNames() {
        Map<String, String> names = new LinkedHashMap<>();
        for (var d : org.departments()) {
            names.put(d.id(), d.name());
        }
        return names;
    }

    private Map<String, String> primaryDept() {
        Map<String, String> out = new LinkedHashMap<>();
        for (DepartmentMember m : org.memberships()) {
            if (m.primary()) {
                out.putIfAbsent(m.userId(), m.departmentId());
            }
        }
        return out;
    }
}
