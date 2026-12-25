package com.superagent.core.advancement;

/**
 * What an advancer may do to a work item, with its risk: {@code 0} done without asking, {@code 1} done and told,
 * {@code 2} only after the person agrees. Only the first ones are used for tasks now; the others are reserved for
 * requirements, to-dos and the project's SuperAgent.
 */
public enum AdvanceAction {
    WAIT(0),
    ANSWER(1),
    APPROVE(1),
    RETRY_STRONGER(1),
    REMIND(0),
    /** Handed to the person: nothing more is done until they act. */
    ESCALATE(0),
    SPLIT(1),
    REASSIGN(1),
    /** Put parallel tasks on one repository in order: one waits for the one before it. */
    ORDER(1),
    /** Propose a new scope for a stuck requirement; only the owner's confirmation applies it. */
    CHANGE_SCOPE(2),
    REPORT(0),
    CLOSE(0);

    private final int risk;

    AdvanceAction(int risk) {
        this.risk = risk;
    }

    public int risk() {
        return risk;
    }
}
