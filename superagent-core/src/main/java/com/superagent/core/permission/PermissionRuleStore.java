package com.superagent.core.permission;

import java.util.List;
import java.util.Optional;

/** Built-in rules of the current company; every call is scoped to it. */
public interface PermissionRuleStore {

    List<PermissionRule> list();

    Optional<PermissionRule> find(String id);

    /** Inserts or replaces the rule by id. */
    PermissionRule save(PermissionRule rule);

    void delete(String id);
}
