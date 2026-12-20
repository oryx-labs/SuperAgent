package com.superagent.core.permission;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** External groups and their members, synced into the current company. */
public interface PermissionGroupStore {

    List<PermissionGroup> groups();

    /** Inserts or replaces the group by id. */
    PermissionGroup saveGroup(PermissionGroup group);

    void deleteGroup(String id);

    List<PermissionGroupMember> membersOf(String userId);

    /** The user ids in one group. */
    List<String> members(String groupId);

    /** Replaces all members of one group (what is not passed is removed). */
    void replaceMembers(String groupId, Collection<String> userIds, Instant syncedAt);
}
