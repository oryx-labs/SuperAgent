package com.superagent.core.requirement;

import java.util.Optional;

/** Scope-change proposals for requirements, keyed by {@link Requirement#ref()} within a scope. Scoped to the company. */
public interface RequirementScopeProposalStore {

    /** Inserts or replaces by id. */
    void save(RequirementScopeProposal proposal);

    /** The newest proposal of the requirement, whatever its status. */
    Optional<RequirementScopeProposal> latest(String scopeId, String ref);

    /** The proposal waiting for its owner, when there is one. */
    default Optional<RequirementScopeProposal> pending(String scopeId, String ref) {
        return latest(scopeId, ref).filter(p -> RequirementScopeProposal.PENDING.equals(p.status()));
    }
}
