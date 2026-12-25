package com.superagent.api.insight;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** The admin dashboard's and security analytics' responses. All amounts are USD unless a display rate says otherwise. */
public final class InsightDtos {

    private InsightDtos() {
    }

    /** The dashboard: the selected range's spend and activity, the fixed 30-day chart, where it went and alerts. */
    public record Dashboard(Instant at, String timezone, String displayCurrency, Double displayRate,
                            Instant from, Instant to, Spend spend, Activity activity, List<DaySpend> daily30,
                            List<Slice> bySource, List<Slice> topModels, List<Rank> topPeople, List<Rank> topAgents,
                            List<Alert> alerts) {
    }

    /** The range's spend and tokens, with the same-length range just before it. */
    public record Spend(Double costUsd, Double previousUsd, long totalTokens, long previousTokens) {
    }

    public record DaySpend(String date, Double costUsd) {
    }

    public record Slice(String key, String label, Double costUsd, double share) {
    }

    /** {@code kind}: agent / superagent / task / project / person; {@code key} is the id to filter by. */
    public record Rank(String key, String kind, String label, String sub, Double costUsd, double share) {
    }

    /**
     * What happened in the range: active agents / people, chat replies and tasks; external writes by system;
     * operations blocked or denied, and how many were blocked in the previous same-length range.
     */
    public record Activity(int activeAgents, int activePeople, long chatReplies, int tasks, int externalWrites,
                           Map<String, Integer> writesBySystem, int blockedOps, int blockedPrevious, int deniedOps) {
    }

    /** Something worth a look: {@code severity} high / medium / low; {@code target} names the view to open. */
    public record Alert(String severity, String type, String title, String detail, String agentId, String userId,
                        String target, Instant at) {
    }

    /** Behavior overview by agent, with the number of actions dropped (queue full) since start. */
    public record SecurityAgents(List<SecurityAgent> items, long dropped, String displayCurrency, Double displayRate) {
    }

    public record SecurityAgent(String agentId, String name, String avatar, String status, String owner,
                                String ownerName, String kind, String model, int collaborators, long turns, int tasks,
                                int externalReads, int externalWrites, int blocked, int failed, int confirmed,
                                Double costUsd, Instant lastActivity) {
    }

    /** Actions matching the filters, newest first, one page at a time. */
    public record SecurityActions(List<Action> items, long total, int page, int size, long dropped,
                                  String displayCurrency, Double displayRate) {
    }

    public record Action(String id, Instant at, String userId, String userName, String agentId, String agentName,
                         String runKind, String sessionId, String taskId, String runId, String system, String tool,
                         String access, String target, String outcome, String reason, String credential) {
    }

    /** Proxy confirmations (decisions SuperAgent made for someone) and tasks handed to their owner. */
    public record Confirmations(List<Confirmation> proxy, List<Takeover> handovers) {
    }

    public record Confirmation(String id, String owner, String ownerName, String projectId, String type,
                               String objectType, String objectId, String objectName, String reason, boolean revocable,
                               String status, Instant at) {
    }

    public record Takeover(String taskId, String title, String user, String userName, String reason, String waitKind,
                           String status, Instant updatedAt) {
    }

    /** An agent's profile: what it may do, what it did recently, and why it was refused. */
    public record AgentProfile(String agentId, String name, String avatar, String status, String owner,
                               String ownerName, String dept, String model, String modelDefault, int collaborators,
                               Instant createdAt, List<Capability> capabilities, ProfileStats stats7d,
                               List<BlockedReason> blockedReasons, List<TimelineItem> timeline) {
    }

    public record Capability(String kind, String text) {
    }

    public record ProfileStats(long turns, int tasks, Double costUsd, int externalWrites, int externalReads,
                               int blocked, int confirmed) {
    }

    public record BlockedReason(String system, String tool, String outcome, String reason, int count, Instant lastAt) {
    }

    public record TimelineItem(Instant at, String kind, String title, String detail, String system, String outcome,
                               String tool, String target, String taskId, String sessionId) {
    }
}
