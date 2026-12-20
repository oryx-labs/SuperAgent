package com.superagent.permission;

import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;

/**
 * The subject's relation to a resource (owner / member / collaborator / viewer / …), as the owning module knows it.
 * Returns null when there is no relation. The relation is a fact, not a decision.
 */
@FunctionalInterface
public interface RelationResolver {

    RelationResolver NONE = (subject, resource) -> null;

    String resolve(Subject subject, ResourceRef resource);
}
