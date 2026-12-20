package com.superagent.permission;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.permission.Decision;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.PermissionRule;

import java.math.BigDecimal;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The platform's built-in rules: an explicit deny wins, then an explicit allow, then the resource type's default
 * policy (relations and risk defaults); with none of those, deny.
 */
public class BuiltinPolicyProvider {

    private static final ObjectMapper JSON = new ObjectMapper();

    public Decision evaluate(PermissionRequest request, ResourceType type, String relation, List<PermissionRule> rules) {
        if (request.subject() == null) {
            return Decision.deny(Decision.SOURCE_BUILTIN, "没有主体", null);
        }
        if (rules != null) {
            for (PermissionRule rule : rules) {
                if (isDeny(rule) && matches(rule, request)) {
                    return Decision.deny(Decision.SOURCE_BUILTIN, "被规则 " + rule.id() + " 禁止", rule.id());
                }
            }
            for (PermissionRule rule : rules) {
                if (isAllow(rule) && matches(rule, request)) {
                    return Decision.allow(Decision.SOURCE_BUILTIN, "被规则 " + rule.id() + " 允许", rule.id());
                }
            }
        }
        DefaultPolicy.Outcome outcome = type == null || type.defaultPolicy() == null
                ? DefaultPolicy.Outcome.DENY
                : type.defaultPolicy().decide(request.subject(), request.action(), request.resource(), relation,
                        request.context());
        if (outcome == DefaultPolicy.Outcome.ALLOW) {
            return Decision.allow(Decision.SOURCE_BUILTIN, "按资源默认策略允许", null);
        }
        if (outcome == DefaultPolicy.Outcome.DENY) {
            return Decision.deny(Decision.SOURCE_BUILTIN, "按资源默认策略拒绝", null);
        }
        return Decision.deny(Decision.SOURCE_BUILTIN, "没有匹配的规则，默认拒绝", null);
    }

    /** The id of an explicit deny rule that matches, or null; used to supplement an external PDP's allows. */
    String denyRule(PermissionRequest request, List<PermissionRule> rules) {
        if (request == null || request.subject() == null || rules == null) {
            return null;
        }
        for (PermissionRule rule : rules) {
            if (isDeny(rule) && matches(rule, request)) {
                return rule.id();
            }
        }
        return null;
    }

    static boolean matches(PermissionRule rule, PermissionRequest request) {
        if (request == null || request.resource() == null) {
            return false;
        }
        if (!Objects.equals(rule.resourceType(), request.resource().type())) {
            return false;
        }
        if (!matchesAction(rule.action(), request.action())) {
            return false;
        }
        if (!matchesResource(rule.resourceId(), request.resource().id())) {
            return false;
        }
        if (!matchesSubject(rule, request.subject())) {
            return false;
        }
        return conditionMatches(rule.condition(), request);
    }

    static boolean matchesAction(String ruleAction, String action) {
        return ruleAction == null || ruleAction.isBlank() || PermissionRule.ANY_ACTION.equals(ruleAction)
                || ruleAction.equals(action);
    }

    static boolean matchesResource(String ruleResourceId, String resourceId) {
        if (ruleResourceId == null || ruleResourceId.isBlank() || PermissionRule.ANY_RESOURCE.equals(ruleResourceId)) {
            return true;
        }
        if (ruleResourceId.endsWith("*")) {
            String prefix = ruleResourceId.substring(0, ruleResourceId.length() - 1);
            return resourceId != null && resourceId.startsWith(prefix);
        }
        return Objects.equals(ruleResourceId, resourceId);
    }

    static boolean matchesSubject(PermissionRule rule, com.superagent.core.permission.Subject subject) {
        String type = rule.subjectType() == null ? "" : rule.subjectType().toUpperCase();
        String id = rule.subjectId() == null ? "" : rule.subjectId();
        return switch (type) {
            case PermissionRule.SUBJECT_ALL -> true;
            case PermissionRule.SUBJECT_ROLE -> subject.roles().stream().anyMatch(r -> r.equalsIgnoreCase(id));
            case PermissionRule.SUBJECT_DEPARTMENT -> subject.departments().contains(id);
            case PermissionRule.SUBJECT_GROUP -> subject.groups().contains(id);
            case PermissionRule.SUBJECT_USER -> Objects.equals(subject.userId(), id);
            case PermissionRule.SUBJECT_AGENT -> subject.agentId() != null && subject.agentId().equals(id);
            default -> false;
        };
    }

    /**
     * A rule's condition (ABAC): a JSON object whose every entry must match the request's context or, for keys the
     * context doesn't carry, the resource's attributes. A value may be a list: matching any one of them is enough.
     * No condition always matches; an unreadable condition never does (fail-closed: an allow doesn't apply).
     */
    static boolean conditionMatches(String condition, PermissionRequest request) {
        if (condition == null || condition.isBlank()) {
            return true;
        }
        JsonNode node;
        try {
            node = JSON.readTree(condition);
        } catch (Exception e) {
            return false;
        }
        if (node == null || !node.isObject()) {
            return false;
        }
        Map<String, Object> context = request.context() == null ? Map.of() : request.context();
        Map<String, Object> attributes = request.resource() == null || request.resource().attributes() == null
                ? Map.of() : request.resource().attributes();
        for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> entry = it.next();
            Object actual = context.containsKey(entry.getKey()) ? context.get(entry.getKey())
                    : attributes.get(entry.getKey());
            if (!matchesValue(entry.getValue(), actual)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesValue(JsonNode expected, Object actual) {
        if (expected.isArray()) {
            for (JsonNode item : expected) {
                if (matchesValue(item, actual)) {
                    return true;
                }
            }
            return false;
        }
        if (actual == null) {
            return expected.isNull();
        }
        if (expected.isBoolean()) {
            return actual instanceof Boolean b ? b == expected.booleanValue()
                    : expected.asText().equalsIgnoreCase(String.valueOf(actual));
        }
        if (expected.isNumber()) {
            try {
                return new BigDecimal(actual.toString()).compareTo(expected.decimalValue()) == 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return expected.isTextual() && expected.asText().equals(String.valueOf(actual));
    }

    private static boolean isDeny(PermissionRule rule) {
        return PermissionRule.DENY.equalsIgnoreCase(rule.effect());
    }

    private static boolean isAllow(PermissionRule rule) {
        return PermissionRule.ALLOW.equalsIgnoreCase(rule.effect());
    }
}
