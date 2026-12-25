package com.superagent.insight;

import com.superagent.api.insight.InsightDtos;
import com.superagent.api.task.TaskDto;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentMemberStore;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.proxyconfirm.ProxyConfirmRecord;
import com.superagent.core.proxyconfirm.ProxyConfirmStore;
import com.superagent.core.security.AgentAction;
import com.superagent.core.security.AgentActionQuery;
import com.superagent.core.security.AgentActionRecorder;
import com.superagent.core.security.AgentActionStats;
import com.superagent.core.security.AgentActionStore;
import com.superagent.core.security.AgentActionToolCount;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskAgentStore;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.usage.UsageGroup;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.cost.usage.TokenUsageService;
import com.superagent.platform.connector.ConnectorService;
import com.superagent.platform.settings.AuditService;
import com.superagent.platform.settings.SettingsService;
import com.superagent.agent.log.AgentLogService;
import com.superagent.skills.SkillService;
import com.superagent.task.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Security analytics: what agents did on outside systems, what was refused, who confirmed decisions for whom,
 * each agent's profile (what it may do against what it did), and suspending an agent.
 */
@Service
public class SecurityService {

    private static final Logger log = LoggerFactory.getLogger(SecurityService.class);
    private static final Set<String> HANDOVER_KINDS = Set.of("CHECK_EXHAUSTED", "REVIEW_STOPPED", "FAILED", "APPROVAL");
    private static final Set<String> ACTIVE_TASKS = Set.of("PENDING", "RUNNING", "WAITING", "NEEDS_CONFIRMATION");

    private final AgentActionStore actions;
    private final AgentActionRecorder recorder;
    private final AgentStore agentStore;
    private final AgentMemberStore members;
    private final UserStore users;
    private final OrgStore org;
    private final TaskStore tasks;
    private final TaskAgentStore taskAgents;
    private final TaskService taskService;
    private final TokenUsageService usage;
    private final SettingsService settings;
    private final AuditService audit;
    private final AgentLogService agentLog;
    private final ProxyConfirmStore confirms;
    private final SkillService skills;
    private final ConnectorService connectors;

    public SecurityService(AgentActionStore actions, AgentActionRecorder recorder, AgentStore agentStore,
                           AgentMemberStore members, UserStore users, OrgStore org, TaskStore tasks,
                           TaskAgentStore taskAgents, TaskService taskService, TokenUsageService usage,
                           SettingsService settings, AuditService audit, AgentLogService agentLog,
                           ProxyConfirmStore confirms, SkillService skills, ConnectorService connectors) {
        this.actions = actions;
        this.recorder = recorder;
        this.agentStore = agentStore;
        this.members = members;
        this.users = users;
        this.org = org;
        this.tasks = tasks;
        this.taskAgents = taskAgents;
        this.taskService = taskService;
        this.usage = usage;
        this.settings = settings;
        this.audit = audit;
        this.agentLog = agentLog;
        this.confirms = confirms;
        this.skills = skills;
        this.connectors = connectors;
    }

    private ZoneId zone() {
        return settings == null ? ZoneId.systemDefault() : settings.reportingZone(null);
    }

    private String currency() {
        return settings == null ? SettingsService.USD : settings.displayCurrency();
    }

    private Double rate() {
        if (settings == null || !SettingsService.CNY.equals(settings.displayCurrency())) {
            return 1.0;
        }
        return settings.cnyExchangeRate().doubleValue();
    }

    // --- behavior overview ---

    public InsightDtos.SecurityAgents agents(Instant from, Instant to, String user, String agentId) {
        Map<String, Agg> byAgent = new HashMap<>();
        for (AgentActionStats s : actions.stats(from, to, user, agentId)) {
            if (s.agentId() == null || s.agentId().isBlank()) {
                continue;
            }
            Agg a = byAgent.computeIfAbsent(s.agentId(), k -> new Agg());
            a.writes += s.writes();
            a.reads += s.reads();
            a.blocked += s.blocked();
            a.failed += s.failed();
            a.confirmed += s.confirmed();
            a.lastAt = later(a.lastAt, s.lastAt());
        }
        Map<String, Agent> known = new LinkedHashMap<>();
        for (Agent a : agentStore.list()) {
            if (a.status() != AgentStatus.DELETED) {
                known.put(a.id(), a);
            }
        }
        Map<String, com.superagent.api.usage.UsageDtos.Total> usageByAgent = new HashMap<>();
        for (var t : usage.breakdown(from, to, zone(), UsageGroup.AGENT)) {
            if (!t.key().isEmpty()) {
                usageByAgent.put(t.key(), t);
            }
        }
        Map<String, Integer> taskCounts = new HashMap<>();
        if (taskAgents != null && tasks != null) {
            for (Task t : tasks.listTasks()) {
                if (t.status() == TaskStatus.DELETED || t.createdAt() == null || t.createdAt().isBefore(from)
                        || !t.createdAt().isBefore(to)) {
                    continue;
                }
                taskAgents.agentOf(t.id()).ifPresent(id -> taskCounts.merge(id, 1, Integer::sum));
            }
        }
        Map<String, String> userNames = userNames();
        Set<String> ids = new LinkedHashSet<>(known.keySet());
        ids.addAll(byAgent.keySet());
        ids.addAll(usageByAgent.keySet());
        List<InsightDtos.SecurityAgent> out = new ArrayList<>();
        for (String id : ids) {
            if (agentId != null && !agentId.isBlank() && !agentId.equals(id)) {
                continue;
            }
            Agent a = known.get(id);
            Agg agg = byAgent.getOrDefault(id, new Agg());
            var u = usageByAgent.get(id);
            String ownerName = a == null || a.owner() == null ? null : userNames.getOrDefault(a.owner(), a.owner());
            long turns = u == null ? 0 : u.runs();
            Double cost = u == null ? null : u.costUsd();
            Instant last = later(agg.lastAt, u == null ? null : u.lastAt());
            int collaborators = members == null ? 0 : members.members(id).size();
            out.add(new InsightDtos.SecurityAgent(id, a == null ? id : a.name(), a == null ? null : a.avatar(),
                    a == null ? null : a.status().name(), a == null ? null : a.owner(), ownerName,
                    a != null && a.isSuper() ? "superagent" : "agent", a == null ? null : a.model(), collaborators,
                    turns, taskCounts.getOrDefault(id, 0), agg.reads, agg.writes, agg.blocked, agg.failed, agg.confirmed,
                    cost, last));
        }
        out.sort(Comparator.comparingInt(InsightDtos.SecurityAgent::blocked).reversed()
                .thenComparing(Comparator.comparingInt(InsightDtos.SecurityAgent::externalWrites).reversed())
                .thenComparing(s -> s.name() == null ? "" : s.name()));
        return new InsightDtos.SecurityAgents(out, recorder == null ? 0 : recorder.dropped(), currency(), rate());
    }

    private static final class Agg {
        int writes;
        int reads;
        int blocked;
        int failed;
        int confirmed;
        Instant lastAt;
    }

    private static Instant later(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.isAfter(b) ? a : b;
    }

    // --- actions list (external operations / refusals) ---

    public InsightDtos.SecurityActions actions(Instant from, Instant to, String user, String agentId, String system,
                                               String outcome, String access, String tool, int page, int size) {
        AgentActionQuery q = new AgentActionQuery(from, to, user, agentId, system, outcome, access, tool, page, size);
        Map<String, String> userNames = userNames();
        Map<String, String> agentNames = agentNames();
        List<InsightDtos.Action> items = actions.query(q).stream()
                .map(a -> new InsightDtos.Action(a.id(), a.at(), a.userId(),
                        a.userId() == null ? null : userNames.getOrDefault(a.userId(), a.userId()), a.agentId(),
                        a.agentId() == null ? null : agentNames.getOrDefault(a.agentId(), a.agentId()), a.runKind(),
                        a.sessionId(), a.taskId(), a.runId(), a.system(), a.tool(), a.access(), a.target(), a.outcome(),
                        a.reason(), a.credential()))
                .toList();
        return new InsightDtos.SecurityActions(items, actions.count(q), q.page(), q.size(),
                recorder == null ? 0 : recorder.dropped(), currency(), rate());
    }

    // --- confirmations and handovers ---

    public InsightDtos.Confirmations confirmations(Instant from, Instant to) {
        Map<String, String> names = userNames();
        List<InsightDtos.Confirmation> proxy = new ArrayList<>();
        for (ProxyConfirmRecord r : confirms.records(null, 500)) {
            if (r.at() == null || r.at().isBefore(from) || !r.at().isBefore(to)) {
                continue;
            }
            String objectName = r.objectId() == null ? null
                    : tasks.findTask(r.objectId()).map(Task::title).orElse(r.objectId());
            proxy.add(new InsightDtos.Confirmation(r.id(), r.owner(),
                    r.owner() == null ? null : names.getOrDefault(r.owner(), r.owner()), r.projectId(),
                    r.type() == null ? null : r.type().name(), r.objectType(), r.objectId(), objectName, r.reason(),
                    r.revocable(), r.status(), r.at()));
        }
        proxy.sort(Comparator.comparing(InsightDtos.Confirmation::at, Comparator.nullsLast(Comparator.reverseOrder())));
        List<InsightDtos.Takeover> handovers = new ArrayList<>();
        if (taskService != null) {
            for (TaskService.WaitingTask w : taskService.waitingTasks()) {
                if (!HANDOVER_KINDS.contains(w.kind().name())) {
                    continue;
                }
                Task t = w.task();
                if (t.updatedAt() != null && (t.updatedAt().isBefore(from) || !t.updatedAt().isBefore(to))) {
                    continue;
                }
                String user = t.createdBy();
                handovers.add(new InsightDtos.Takeover(t.id(), t.title(), user,
                        user == null ? null : names.getOrDefault(user, user),
                        w.question() == null ? null : w.question().text(), w.kind().name(), t.status().name(),
                        t.updatedAt()));
            }
        }
        return new InsightDtos.Confirmations(proxy, handovers);
    }

    // --- one agent's profile ---

    public InsightDtos.AgentProfile profile(String agentId) {
        Agent agent = agentStore.find(agentId).filter(a -> a.status() != AgentStatus.DELETED)
                .orElseThrow(() -> new NotFoundException("Agent 不存在：" + agentId));
        Instant now = Instant.now();
        ZoneId zone = zone();
        Instant from7 = now.minus(Duration.ofDays(7));
        Map<String, String> names = userNames();
        String ownerName = agent.owner() == null ? null : names.getOrDefault(agent.owner(), agent.owner());
        String dept = departmentOf(agent.owner());
        int collaborators = members == null ? 0 : members.members(agentId).size();

        List<InsightDtos.Capability> capabilities = new ArrayList<>();
        String defaultModel = settings == null ? null : settings.get().agentDefaultModel();
        capabilities.add(new InsightDtos.Capability("model", agent.model() != null ? agent.model()
                : defaultModel != null ? defaultModel : ""));
        if (skills != null && agent.owner() != null) {
            try {
                skills.forAgent(agentId, agent.owner()).forEach(s -> capabilities.add(
                        new InsightDtos.Capability("skill", s.name())));
            } catch (RuntimeException e) {
                log.debug("could not list skills of agent {}: {}", agentId, e.toString());
            }
        }
        if (connectors != null && agent.owner() != null) {
            try {
                var cs = connectors.agentConnectors(agent.owner());
                cs.ready().forEach(name -> capabilities.add(new InsightDtos.Capability("connector", name)));
                cs.unauthorized().forEach(m -> capabilities.add(
                        new InsightDtos.Capability("connector_missing", m.name())));
            } catch (RuntimeException e) {
                log.debug("could not list connectors of {}: {}", agent.owner(), e.toString());
            }
        }
        if (agentLog != null) {
            try {
                agentLog.list(agentId, AgentLogService.SETTINGS, 3)
                        .forEach(l -> capabilities.add(new InsightDtos.Capability("change", l.summary())));
            } catch (RuntimeException e) {
                log.debug("could not list settings changes of agent {}: {}", agentId, e.toString());
            }
        }

        var filter = new com.superagent.api.usage.UsageDtos.Filter(null, null, agentId, null, null, null, null);
        Double cost = null;
        long turns = 0;
        try {
            var total = usage.totalBetween(from7, now, zone, filter);
            cost = total.costUsd();
            turns = usage.chatRepliesBetween(from7, now, zone, filter);
        } catch (RuntimeException e) {
            log.debug("could not read usage of agent {}: {}", agentId, e.toString());
        }
        Agg agg = new Agg();
        for (AgentActionStats s : actions.stats(from7, now, null, agentId)) {
            agg.writes += s.writes();
            agg.reads += s.reads();
            agg.blocked += s.blocked();
            agg.confirmed += s.confirmed();
            agg.lastAt = later(agg.lastAt, s.lastAt());
        }
        int tasksCount = 0;
        if (taskAgents != null && tasks != null) {
            for (String id : taskAgents.tasksForAgent(agentId)) {
                Task t = tasks.findTask(id).orElse(null);
                if (t != null && t.status() != TaskStatus.DELETED && t.createdAt() != null
                        && !t.createdAt().isBefore(from7)) {
                    tasksCount++;
                }
            }
        }
        InsightDtos.ProfileStats stats = new InsightDtos.ProfileStats(turns, tasksCount, cost, agg.writes, agg.reads,
                agg.blocked, agg.confirmed);
        List<InsightDtos.BlockedReason> reasons = actions.toolCounts(from7, now,
                        Set.of(AgentAction.DENIED, AgentAction.BLOCKED), null, agentId).stream().limit(10)
                .map(c -> new InsightDtos.BlockedReason(c.system(), c.tool(), c.outcome(), c.reason(), c.count(),
                        c.lastAt()))
                .toList();
        List<InsightDtos.TimelineItem> timeline = new ArrayList<>();
        for (AgentAction a : actions.query(new AgentActionQuery(from7, now, null, agentId, null, null, null, null,
                1, 50))) {
            String title = systemLabel(a.system()) + " · " + (a.tool() == null ? "操作" : a.tool())
                    + (a.target() == null ? "" : " · " + a.target());
            timeline.add(new InsightDtos.TimelineItem(a.at(), "action", title,
                    a.outcome() + (a.reason() == null ? "" : " · " + a.reason()), a.system(), a.outcome(), a.tool(),
                    a.target(), a.taskId(), a.sessionId()));
        }
        if (agentLog != null) {
            try {
                agentLog.list(agentId, null, 30).forEach(l -> timeline.add(new InsightDtos.TimelineItem(l.at(), "log",
                        l.summary(), l.detail(), null, null, null, null, null, null)));
            } catch (RuntimeException e) {
                log.debug("could not read log of agent {}: {}", agentId, e.toString());
            }
        }
        timeline.sort(Comparator.comparing(InsightDtos.TimelineItem::at,
                Comparator.nullsLast(Comparator.reverseOrder())));
        List<InsightDtos.TimelineItem> shown = timeline.stream().limit(60).toList();
        return new InsightDtos.AgentProfile(agentId, agent.name(), agent.avatar(), agent.status().name(), agent.owner(),
                ownerName, dept, agent.model(), defaultModel, collaborators, agent.createdAt(), capabilities, stats,
                reasons, shown);
    }

    private com.superagent.runtime.mcp.McpGrants grants; // null in tests: no live grants to revoke
    private com.superagent.agent.chat.ChatService chat; // null in tests: no live chat turns to stop
    private com.superagent.core.gateway.ModelRunLeaseService modelRunLeases; // null in tests: no live run tokens

    @Autowired(required = false)
    void setModelRunLeases(com.superagent.core.gateway.ModelRunLeaseService modelRunLeases) {
        this.modelRunLeases = modelRunLeases;
    }

    @Autowired(required = false)
    void setGrants(com.superagent.runtime.mcp.McpGrants grants) {
        this.grants = grants;
    }

    @Autowired(required = false)
    void setChat(com.superagent.agent.chat.ChatService chat) {
        this.chat = chat;
    }

    /**
     * A departure (or a disabled account) revokes every live MCP grant and model-run token the person held, and ends
     * the tasks they started that are still running (docs §5.8).
     */
    @org.springframework.context.event.EventListener
    public void onLeft(com.superagent.core.tenant.EmployeeLeft left) {
        com.superagent.core.tenant.TenantContext.run(left.companyId(), () -> {
            if (grants != null) {
                grants.revokeByOwner(left.userId());
            }
            if (modelRunLeases != null) {
                modelRunLeases.revokeByPayer(left.companyId(), left.userId());
            }
            if (taskService != null) {
                for (TaskDto t : taskService.list(left.userId())) {
                    if (t.status() != null && ACTIVE_TASKS.contains(t.status())) {
                        try {
                            taskService.stop(t.id(), t.createdBy());
                        } catch (RuntimeException e) {
                            log.info("could not stop task {} of {} who left: {}", t.id(), left.userId(), e.toString());
                        }
                    }
                }
            }
        });
    }

    // --- suspend an agent ---

    /**
     * Stops an agent: new chats and tasks are refused, running tasks are ended, its live MCP grants are revoked, and
     * the change is audited.
     */
    public InsightDtos.AgentProfile suspend(String agentId, String actor) {
        Agent agent = agentStore.find(agentId).filter(a -> a.status() != AgentStatus.DELETED)
                .orElseThrow(() -> new NotFoundException("Agent 不存在：" + agentId));
        agentStore.update(agent.withStatus(AgentStatus.SUSPENDED));
        int stopped = 0;
        if (taskService != null) {
            try {
                for (TaskDto t : taskService.listForAgent(agentId)) {
                    if (t.status() != null && ACTIVE_TASKS.contains(t.status())) {
                        try {
                            taskService.stop(t.id(), t.createdBy());
                            stopped++;
                        } catch (RuntimeException e) {
                            log.info("could not stop task {} of suspended agent {}: {}", t.id(), agentId, e.toString());
                        }
                    }
                }
            } catch (RuntimeException e) {
                log.warn("could not list tasks of suspended agent {}: {}", agentId, e.toString());
            }
        }
        int revoked = grants == null ? 0 : grants.revokeByAgent(agentId);
        int tokens = modelRunLeases == null ? 0 : modelRunLeases.revokeByAgent(agentId);
        int turns = chat == null ? 0 : chat.stopAgentTurns(agentId);
        if (audit != null) {
            audit.record(actor, "security.agent.suspend", "agent", agentId, agent.name(),
                    "suspended; stopped " + stopped + " task(s); revoked " + revoked + " grant(s); revoked " + tokens
                            + " run token(s); stopped " + turns + " chat turn(s)");
        }
        return profile(agentId);
    }

    private String departmentOf(String userId) {
        if (org == null || userId == null) {
            return null;
        }
        for (DepartmentMember m : org.memberships()) {
            if (m.primary() && userId.equals(m.userId())) {
                return org.department(m.departmentId()).map(d -> d.name()).orElse(m.departmentId());
            }
        }
        return null;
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
            case "quota" -> "额度";
            default -> system;
        };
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
        for (Agent a : agentStore.list()) {
            names.put(a.id(), a.name());
        }
        return names;
    }
}
