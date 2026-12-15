package com.superagent.core.inbox;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface InboxTodoStore {

    /** Insert or replace by id. */
    void save(InboxTodo todo);

    Optional<InboxTodo> find(String id);

    /** The owner's to-dos, newest first. */
    List<InboxTodo> list(String owner);

    /** Still-open to-dos untouched since {@code cutoff}, oldest first: what advancement may nudge. */
    default List<InboxTodo> openBefore(Instant cutoff, int limit) {
        return List.of();
    }
}
