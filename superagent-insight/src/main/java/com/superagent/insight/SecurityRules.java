package com.superagent.insight;

import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.audit.AuditEventStore;
import com.superagent.core.security.AgentAction;
import com.superagent.core.security.AgentActionQuery;
import com.superagent.core.security.AgentActionStore;
import com.superagent.core.security.AgentActionToolCount;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.cost.usage.TokenUsageService;
import com.superagent.platform.settings.AuditService;
import com.superagent.platform.settings.SettingsService;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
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
 * The security detection rules (docs/superagent-agent-security.html §6.1), shared by the dashboard's "needs you"
 * list and the notification detectors so the two never disagree. Each finding is one rule on one object (an agent,
 * a person, or the company): {@code fingerprint} identifies it for the alert store, and the same finding seen
 * again in a later window is the same alert, not another one.
 */
@org.springframework.stereotype.Component
public class SecurityRules {

    public static final String EGRESS = "egress";
    public static final String ISOLATION = "isolation";
    public static final String PERMISSION = "permission";
    public static final String SPEND = "spend";
    public static final String SHARED_WRITE = "shared_write";
    public static final String WRITE_SPIKE = "write_spike";
    public static final String FIRST_WRITE = "first_write";
    public static final String OFF_HOURS = "off_hours";

    private static final Set<String> NON_EXTERNAL = Set.of("egress", "gateway", "quota", "platform");
    private static final Set<String> WRITE_OUTCOMES = Set.of(AgentAction.OK, AgentAction.FAILED, AgentAction.CONFIRMED);
    private static final DateTimeFormatter LEADING_TIME = DateTimeFormatter.ofPattern("HH:mm");

    /** Per-company thresholds; the defaults are what the doc lists. */
    public record Thresholds(int permissionDenyCount, int writeSpikeFactor, int offHoursWrites, int offHoursStart,
                             int offHoursEnd, double spendFactor, double spendMinUsd) {

        public static Thresholds defaults() {
            return new Thresholds(3, 5, 10, 22, 7, SettingsService.DEFAULT_SPEND_ANOMALY_FACTOR,
                    SettingsService.DEFAULT_SPEND_ANOMALY_MIN_USD);
        }
    }

    /** One rule hit. {@code rule} is the type the dashboard shows and the fingerprint's prefix. */
    public record Finding(String rule, String severity, String title, String detail, String agentId, String userId,
                          String target, Instant at, String fingerprint) {
    }

    private final AgentActionStore actions;
    private final AuditService audit;
    private final TokenUsageService usage;
    private final AgentStore agents;
    private final UserStore users;

    public SecurityRules(AgentActionStore actions, AuditService audit, TokenUsageService usage, AgentStore agents,
                         UserStore users) {
        this.actions = actions;
        this.audit = audit;
        this.usage = usage;
        this.agents = agents;
        this.users = users;
    }

    /** Every rule for the window {@code [from, to)}, grouped per object. */
    public List<Finding> findings(Instant from, Instant to, ZoneId zone, Thresholds thresholds) {
        Map<String, String> userNames = userNames();
        Map<String, String> agentNames = agentNames();
        List<Finding> out = new ArrayList<>();
        out.addAll(egress(from, to, zone, agentNames, userNames));
        out.addAll(isolation(from, to, zone));
        out.addAll(permissionDenied(from, to, agentNames, thresholds));
        out.addAll(spendAnomaly(from, to, zone, agentNames, userNames, thresholds));
        out.addAll(sharedWrites(from, to, agentNames));
        out.addAll(firstWrites(from, to, agentNames));
        out.addAll(offHours(from, to, zone, agentNames, thresholds));
        out.addAll(writeSpike(to, agentNames, thresholds));
        return out;
    }

    private List<Finding> egress(Instant from, Instant to, ZoneId zone, Map<String, String> agentNames,
                                 Map<String, String> userNames) {
        List<Finding> out = new ArrayList<>();
        Map<String, List<AgentAction>> byAgent = new LinkedHashMap<>();
        for (AgentAction a : actions.query(new AgentActionQuery(from, to, null, null, "egress",
                AgentAction.BLOCKED, null, null, 1, 200))) {
            byAgent.computeIfAbsent(a.agentId() == null ? "" : a.agentId(), k -> new ArrayList<>()).add(a);
        }
        byAgent.forEach((agentId, list) -> {
            AgentAction last = list.stream().max(Comparator.comparing(AgentAction::at)).orElse(list.get(0));
            Set<String> hosts = new LinkedHashSet<>();
            list.forEach(a -> {
                if (a.target() != null) {
                    hosts.add(a.target());
                }
            });
            String agent = agentNames.getOrDefault(agentId, "某个 Agent");
            String user = last.userId() == null ? null : userNames.getOrDefault(last.userId(), last.userId());
            String hostText = hosts.isEmpty() ? "" : "：" + String.join("、", hosts.stream().limit(3).toList());
            String title = "“" + agent + "”" + (user == null ? "" : "（" + user + "）") + " " + list.size()
                    + " 次访问未放行的地址被拦" + hostText;
            String link = "security-actions?outcome=blocked&system=egress&agent=" + agentId;
            out.add(new Finding(EGRESS, "high", title, "出网拦截 · 最近一次 " + LEADING_TIME.format(last.at().atZone(zone)),
                    agentId, last.userId(), link, last.at(), "security:egress:" + agentId));
        });
        return out;
    }

    private List<Finding> isolation(Instant from, Instant to, ZoneId zone) {
        if (audit == null) {
            return List.of();
        }
        AuditEventStore.AuditPage refused = audit.list(List.of("isolation.refuse"), null, from, to, 1, 20);
        if (refused.total() <= 0) {
            return List.of();
        }
        Instant at = refused.items().isEmpty() ? Instant.now() : refused.items().get(0).createdAt();
        return List.of(new Finding(ISOLATION, "high", "有 " + refused.total() + " 次任务因隔离级别不足被拒",
                "沙箱拦截 · 最近一次 " + LEADING_TIME.format(at.atZone(zone)), null, null,
                "audit?action=isolation.refuse", at, "security:isolation"));
    }

    private List<Finding> permissionDenied(Instant from, Instant to, Map<String, String> agentNames,
                                           Thresholds thresholds) {
        List<Finding> out = new ArrayList<>();
        for (AgentActionToolCount c : actions.toolCounts(from, to, Set.of(AgentAction.DENIED), null, null)) {
            if (c.count() < thresholds.permissionDenyCount()) {
                continue;
            }
            String agent = c.agentId() == null ? "某个 Agent" : agentNames.getOrDefault(c.agentId(), c.agentId());
            String tool = c.tool() == null ? "工具" : c.tool();
            String title = "“" + agent + "”调用 " + tool + " 被权限拒绝 " + c.count() + " 次";
            String link = "security-actions?outcome=denied&agent=" + (c.agentId() == null ? "" : c.agentId());
            out.add(new Finding(PERMISSION, "medium", title, "权限拒绝 · " + systemLabel(c.system()), c.agentId(), null,
                    link, c.lastAt(), "security:permission:" + c.agentId() + ":" + c.system() + ":" + c.tool()));
        }
        return out;
    }

    private List<Finding> spendAnomaly(Instant from, Instant to, ZoneId zone, Map<String, String> agentNames,
                                       Map<String, String> userNames, Thresholds thresholds) {
        double factor = thresholds.spendFactor();
        double minUsd = thresholds.spendMinUsd();
        double days = Math.max(1.0, Duration.between(from, to).toSeconds() / 86400.0);
        Instant avgFrom = from.minus(Duration.ofDays(30));
        Map<String, Double> avgUser = costBy(usage.breakdown(avgFrom, from, zone, com.superagent.core.usage.UsageGroup.USER));
        Map<String, Double> avgAgent = costBy(usage.breakdown(avgFrom, from, zone, com.superagent.core.usage.UsageGroup.AGENT));
        List<Finding> out = new ArrayList<>();
        for (var t : usage.breakdown(from, to, zone, com.superagent.core.usage.UsageGroup.USER)) {
            if (t.costUsd() == null || t.key().isEmpty() || DashboardService.SYSTEM.equals(t.key())) {
                continue;
            }
            double avg = avgUser.getOrDefault(t.key(), 0.0) / 30.0 * days;
            if (t.costUsd() >= minUsd * days && t.costUsd() >= factor * avg) {
                String name = userNames.getOrDefault(t.key(), t.key());
                String title = name + " 花费 " + money(t.costUsd()) + "，是之前日均的 "
                        + (avg > 0 ? String.format(Locale.ROOT, "%.1f", t.costUsd() / avg) : "∞") + " 倍";
                out.add(new Finding(SPEND, "high", title, "花费异常 · 用户", null, t.key(),
                        "usage-people?user=" + t.key(), to, "security:spend:user:" + t.key()));
            }
        }
        for (var t : usage.breakdown(from, to, zone, com.superagent.core.usage.UsageGroup.AGENT)) {
            if (t.costUsd() == null || t.key().isEmpty()) {
                continue;
            }
            double avg = avgAgent.getOrDefault(t.key(), 0.0) / 30.0 * days;
            if (t.costUsd() >= minUsd * days && t.costUsd() >= factor * avg) {
                String name = agentNames.getOrDefault(t.key(), t.key());
                String title = "Agent “" + name + "” 花费 " + money(t.costUsd()) + "，是之前日均的 "
                        + (avg > 0 ? String.format(Locale.ROOT, "%.1f", t.costUsd() / avg) : "∞") + " 倍";
                out.add(new Finding(SPEND, "high", title, "花费异常 · Agent", t.key(), null,
                        "usage-agents?agent=" + t.key(), to, "security:spend:agent:" + t.key()));
            }
        }
        return out;
    }

    private List<Finding> sharedWrites(Instant from, Instant to, Map<String, String> agentNames) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, AgentAction> last = new LinkedHashMap<>();
        for (AgentAction a : writes(from, to)) {
            if (!AgentAction.SHARED.equals(a.credential()) || NON_EXTERNAL.contains(a.system())) {
                continue;
            }
            String key = (a.agentId() == null ? "" : a.agentId()) + "|" + a.system();
            counts.merge(key, 1, Integer::sum);
            last.merge(key, a, (x, y) -> x.at().isAfter(y.at()) ? x : y);
        }
        List<Finding> out = new ArrayList<>();
        counts.forEach((key, n) -> {
            String[] parts = key.split("\\|", 2);
            AgentAction a = last.get(key);
            String agent = agentNames.getOrDefault(parts[0], "某个 Agent");
            String title = "“" + agent + "”用共享凭据写入" + systemLabel(parts[1]) + " " + n + " 次";
            String link = "security-actions?system=" + parts[1] + "&agent=" + parts[0];
            out.add(new Finding(SHARED_WRITE, "high", title, "共享凭据写操作", parts[0], a.userId(), link, a.at(),
                    "security:shared_write:" + key));
        });
        return out;
    }

    private List<Finding> firstWrites(Instant from, Instant to, Map<String, String> agentNames) {
        Set<String> pairs = new LinkedHashSet<>();
        Map<String, AgentAction> first = new LinkedHashMap<>();
        for (AgentAction a : writes(from, to)) {
            if (NON_EXTERNAL.contains(a.system()) || a.system() == null) {
                continue;
            }
            String key = (a.agentId() == null ? "" : a.agentId()) + "|" + a.system();
            if (pairs.add(key)) {
                first.put(key, a);
            }
        }
        List<Finding> out = new ArrayList<>();
        for (String key : pairs) {
            String[] parts = key.split("\\|", 2);
            if (parts[0].isEmpty()) {
                continue;
            }
            long before = actions.count(new AgentActionQuery(null, from, null, parts[0], parts[1], null,
                    AgentAction.WRITE, null, 1, 1));
            if (before > 0) {
                continue;
            }
            AgentAction a = first.get(key);
            String agent = agentNames.getOrDefault(parts[0], "某个 Agent");
            String title = "“" + agent + "”第一次写入" + systemLabel(parts[1]);
            String link = "security-actions?system=" + parts[1] + "&agent=" + parts[0];
            out.add(new Finding(FIRST_WRITE, "medium", title, "首次写新系统", parts[0], a.userId(), link, a.at(),
                    "security:first_write:" + key));
        }
        return out;
    }

    private List<Finding> offHours(Instant from, Instant to, ZoneId zone, Map<String, String> agentNames,
                                   Thresholds thresholds) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, AgentAction> last = new LinkedHashMap<>();
        for (AgentAction a : writes(from, to)) {
            if (NON_EXTERNAL.contains(a.system())) {
                continue;
            }
            LocalTime t = a.at().atZone(zone).toLocalTime();
            int h = t.getHour();
            boolean night = thresholds.offHoursStart() > thresholds.offHoursEnd()
                    ? h >= thresholds.offHoursStart() || h < thresholds.offHoursEnd()
                    : h >= thresholds.offHoursStart() && h < thresholds.offHoursEnd();
            if (!night) {
                continue;
            }
            String key = a.agentId() == null ? "" : a.agentId();
            counts.merge(key, 1, Integer::sum);
            last.merge(key, a, (x, y) -> x.at().isAfter(y.at()) ? x : y);
        }
        List<Finding> out = new ArrayList<>();
        counts.forEach((agentId, n) -> {
            if (n < thresholds.offHoursWrites()) {
                return;
            }
            AgentAction a = last.get(agentId);
            String agent = agentNames.getOrDefault(agentId, "某个 Agent");
            String title = "“" + agent + "”在非工作时间写入外部系统 " + n + " 次";
            out.add(new Finding(OFF_HOURS, "medium", title, "非工作时间大量写操作", agentId, a.userId(),
                    "security-actions?agent=" + agentId, a.at(), "security:off_hours:" + agentId));
        });
        return out;
    }

    /** Writes in the last hour against the 7-day hourly average (all writes, any system). */
    private List<Finding> writeSpike(Instant now, Map<String, String> agentNames, Thresholds thresholds) {
        Instant hourAgo = now.minus(Duration.ofHours(1));
        Map<String, Long> week = new LinkedHashMap<>();
        for (var s : actions.stats(now.minus(Duration.ofDays(7)), now, null, null)) {
            week.merge(s.agentId() == null ? "" : s.agentId(), (long) s.writes(), Long::sum);
        }
        Map<String, Long> hour = new LinkedHashMap<>();
        for (var s : actions.stats(hourAgo, now, null, null)) {
            hour.merge(s.agentId() == null ? "" : s.agentId(), (long) s.writes(), Long::sum);
        }
        List<Finding> out = new ArrayList<>();
        hour.forEach((agentId, n) -> {
            double avgHourly = week.getOrDefault(agentId, 0L) / (7.0 * 24.0);
            if (n < thresholds.writeSpikeFactor() * Math.max(avgHourly, 1.0)) {
                return;
            }
            String agent = agentNames.getOrDefault(agentId, "某个 Agent");
            String title = "“" + agent + "”一小时内写入外部系统 " + n + " 次，是平时每小时 "
                    + String.format(Locale.ROOT, "%.1f", avgHourly) + " 倍以上";
            out.add(new Finding(WRITE_SPIKE, "high", title, "外部写突增", agentId, null,
                    "security-actions?agent=" + agentId, now, "security:write_spike:" + agentId));
        });
        return out;
    }

    /** Writes that actually happened (external or not, filtered by the caller): newest first, one page. */
    private List<AgentAction> writes(Instant from, Instant to) {
        return actions.query(new AgentActionQuery(from, to, null, null, null, null, AgentAction.WRITE, null, 1, 200))
                .stream().filter(a -> WRITE_OUTCOMES.contains(a.outcome())).toList();
    }

    private Map<String, String> userNames() {
        Map<String, String> names = new LinkedHashMap<>();
        if (users != null) {
            for (User u : users.listUsers()) {
                names.put(u.id(), u.displayName() == null || u.displayName().isBlank() ? u.username() : u.displayName());
            }
        }
        return names;
    }

    private Map<String, String> agentNames() {
        Map<String, String> names = new LinkedHashMap<>();
        if (agents != null) {
            for (Agent a : agents.list()) {
                names.put(a.id(), a.name());
            }
        }
        return names;
    }

    private static Map<String, Double> costBy(List<com.superagent.api.usage.UsageDtos.Total> totals) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (var t : totals) {
            if (t.costUsd() != null) {
                out.merge(t.key(), t.costUsd(), Double::sum);
            }
        }
        return out;
    }

    private static String money(double usd) {
        return String.format(Locale.ROOT, "$%.2f", usd);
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
}
