package com.superagent.core.project;

import java.util.List;
import java.util.Map;

/**
 * The departments a project is visible to. A project with none is what it always was: its members only. One with
 * departments can be read by anybody in them (they still change nothing), which is settled when the project is read.
 */
public interface ProjectDepartmentStore {

    List<String> list(String projectId);

    /** Every project's departments in the current company; a project with none is absent. */
    Map<String, List<String>> all();

    /** Replaces the project's departments. */
    void save(String projectId, List<String> departmentIds);

    void deleteByProject(String projectId);
}
