package com.superagent.core.project;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistence of a project's command queue, per company. */
public interface ProjectCommandStore {

    void save(ProjectCommand command);

    Optional<ProjectCommand> find(String id);

    /** The command with {@code externalKey} in the project, if any (channel messages deduplicate on it). */
    Optional<ProjectCommand> findByExternal(String projectId, String externalKey);

    /** The project's commands, newest first. */
    List<ProjectCommand> list(String projectId);

    /** The project's pending commands, oldest first. */
    List<ProjectCommand> listPending(String projectId);

    /** Marks those of {@code ids} still pending as handled, with the tasks the round made for them. */
    void markHandled(String projectId, List<String> ids, List<String> taskIds, Instant at);

    /** Removes handled commands handled before {@code before}; how many went. */
    int deleteHandledBefore(Instant before);

    /** Ids of projects that have pending commands now. */
    List<String> projectsWithPending();
}
