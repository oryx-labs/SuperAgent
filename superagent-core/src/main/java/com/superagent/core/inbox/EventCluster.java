package com.superagent.core.inbox;

import java.time.Instant;
import java.util.UUID;

/**
 * One thing being worked on, built from the messages about it: a person's event or a project's event. Messages keep
 * their own rows; the cluster is the unit that gets triaged, decided on and advanced.
 */
public record EventCluster(
        String id,
        String clusterKey,
        /** user | project */
        String scope,
        String owner,
        String projectId,
        String title,
        String summary,
        State state,
        String lastMessageId,
        Instant lastActivityAt,
        Instant createdAt,
        Instant updatedAt) {

    public static final String USER = "user";
    public static final String PROJECT = "project";

    public enum State { OPEN, ACTIVE, WAITING_HUMAN, ACTING, DONE, ARCHIVED }

    public static EventCluster open(String clusterKey, String scope, String owner, String projectId, String title,
                                    Instant at) {
        return new EventCluster(UUID.randomUUID().toString(), clusterKey, scope, owner, projectId, title, null,
                State.OPEN, null, at, at, at);
    }

    /** A message joined: the cluster stays open again if it had been closed, and its activity moves forward. */
    public EventCluster touched(String messageId, Instant at) {
        return new EventCluster(id, clusterKey, scope, owner, projectId, title, summary,
                state == State.DONE || state == State.ARCHIVED ? State.OPEN : state,
                messageId, at, createdAt, at);
    }

    public EventCluster withState(State next, Instant at) {
        return new EventCluster(id, clusterKey, scope, owner, projectId, title, summary, next,
                lastMessageId, lastActivityAt, createdAt, at);
    }

    public EventCluster withSummary(String next, Instant at) {
        return new EventCluster(id, clusterKey, scope, owner, projectId, title, next, state,
                lastMessageId, lastActivityAt, createdAt, at);
    }
}
