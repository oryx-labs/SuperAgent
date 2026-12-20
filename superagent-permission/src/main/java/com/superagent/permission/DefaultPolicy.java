package com.superagent.permission;

import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;

import java.util.Map;

/** What a resource type allows when no explicit rule matched. */
@FunctionalInterface
public interface DefaultPolicy {

    enum Outcome {
        ALLOW,
        DENY,
        /** No opinion: the engine denies by default. */
        ABSTAIN
    }

    Outcome decide(Subject subject, String action, ResourceRef resource, String relation, Map<String, Object> context);

    DefaultPolicy DENY = (subject, action, resource, relation, context) -> Outcome.DENY;

    static DefaultPolicy of(Outcome outcome) {
        return (subject, action, resource, relation, context) -> outcome;
    }
}
