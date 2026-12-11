package com.superagent.core.org;

/**
 * One person in one department. A person may be in several; exactly one is their primary — what visibility and
 * notifications go by. {@code title} is the job title shown on the organisation page.
 */
public record DepartmentMember(String userId, String departmentId, boolean primary, String title) {
}
