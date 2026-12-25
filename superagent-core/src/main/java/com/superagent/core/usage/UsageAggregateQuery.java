package com.superagent.core.usage;

import com.superagent.core.gateway.GatewayReportMode;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;

/**
 * One aggregate read of the usage ledger: the rows between {@code from} (inclusive) and {@code to} (exclusive),
 * after the report-mode dedupe, grouped by {@code groups} (and always by model, so each model's tokens can be
 * priced). The filters are exact matches; null = any, and an empty string for {@code agentId} / {@code projectId} /
 * {@code taskId} means "none" (the row has no such id).
 */
public record UsageAggregateQuery(Instant from, Instant to, GatewayReportMode mode, ZoneId zone, Set<UsageGroup> groups,
                                  Set<String> users, String agentId, String projectId, String taskId, String model,
                                  String source) {

    public UsageAggregateQuery {
        groups = groups == null ? Set.of() : Set.copyOf(groups);
        users = users == null ? null : Set.copyOf(users);
        mode = mode == null ? GatewayReportMode.LEGACY : mode;
        zone = zone == null ? ZoneId.systemDefault() : zone;
    }

    public static UsageAggregateQuery of(Instant from, Instant to, GatewayReportMode mode, ZoneId zone,
                                         UsageGroup... groups) {
        return new UsageAggregateQuery(from, to, mode, zone, Set.of(groups), null, null, null, null, null, null);
    }

    public UsageAggregateQuery withUsers(Set<String> users) {
        return new UsageAggregateQuery(from, to, mode, zone, groups, users, agentId, projectId, taskId, model, source);
    }

    public UsageAggregateQuery withAgentId(String agentId) {
        return new UsageAggregateQuery(from, to, mode, zone, groups, users, agentId, projectId, taskId, model, source);
    }

    public UsageAggregateQuery withProjectId(String projectId) {
        return new UsageAggregateQuery(from, to, mode, zone, groups, users, agentId, projectId, taskId, model, source);
    }

    public UsageAggregateQuery withTaskId(String taskId) {
        return new UsageAggregateQuery(from, to, mode, zone, groups, users, agentId, projectId, taskId, model, source);
    }

    public UsageAggregateQuery withModel(String model) {
        return new UsageAggregateQuery(from, to, mode, zone, groups, users, agentId, projectId, taskId, model, source);
    }

    public UsageAggregateQuery withSource(String source) {
        return new UsageAggregateQuery(from, to, mode, zone, groups, users, agentId, projectId, taskId, model, source);
    }

    public boolean grouped(UsageGroup group) {
        return groups.contains(group);
    }
}
