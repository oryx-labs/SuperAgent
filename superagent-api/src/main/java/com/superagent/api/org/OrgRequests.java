package com.superagent.api.org;

import java.util.List;

/** Bodies the organisation endpoints accept. */
public final class OrgRequests {

    /** Create or rename a department; a null {@code parentId} makes it a root. */
    public record SaveDepartment(String name, String parentId, String managerUserId, Integer sortOrder) {
    }

    /**
     * A person's placement: the departments they are in, which one is primary, their title, manager and roles.
     * {@code departmentIds} empty means unassigned. A null field leaves that part as it is.
     */
    public record SaveMember(List<String> departmentIds, String primaryDepartmentId, String title,
                             String managerUserId, List<String> roles) {
    }

    /** Pending members to activate; {@code ids} empty or null activates everyone waiting. */
    public record ActivatePending(List<String> ids) {
    }

    /** The member who becomes the company's new owner. */
    public record TransferOwner(String userId) {
    }

    /**
     * What to do with a directory sync conflict: {@code dismiss} leaves the person alone, {@code bind} links the
     * directory account to {@code userId} so later syncs match it.
     */
    public record ResolveConflict(String action, String userId) {
    }

    private OrgRequests() {
    }
}
