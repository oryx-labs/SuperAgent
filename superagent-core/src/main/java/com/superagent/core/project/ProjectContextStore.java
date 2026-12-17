package com.superagent.core.project;

import java.util.List;
import java.util.Optional;

/** A project's repositories and brief: what its agents share. Its memory is facts in the shared memory model. */
public interface ProjectContextStore {

    /** The project's repositories in their order. */
    List<ProjectRepo> repos(String projectId);

    /** Inserts or replaces by id. */
    void saveRepo(ProjectRepo repo);

    void deleteRepo(String projectId, String repoId);

    Optional<ProjectBrief> brief(String projectId);

    /** Inserts or replaces by project. */
    void saveBrief(ProjectBrief brief);
}
