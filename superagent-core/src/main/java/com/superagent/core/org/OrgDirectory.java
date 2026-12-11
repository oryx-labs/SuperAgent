package com.superagent.core.org;

import java.util.List;
import java.util.Map;

/**
 * Who reports to whom and where people sit, read by inbox triage and {@code /me}. The organisation itself is
 * edited through {@link OrgStore}; this is the narrow read side other modules depend on.
 */
public interface OrgDirectory {

    /** user id → their manager's user id, for everyone who has one. */
    Map<String, String> managers();

    /** The user's departments as paths from the root ({@code 技术中心/后端组}); empty when unassigned. */
    List<String> departmentPaths(String userId);
}
