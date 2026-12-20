package com.superagent.permission;

import com.superagent.core.error.NotFoundException;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.permission.PermissionGroupMember;
import com.superagent.core.permission.PermissionGroupStore;
import com.superagent.core.permission.Subject;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserIdentity;
import com.superagent.core.user.UserIdentityStore;
import com.superagent.core.user.UserStore;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Builds the permission subject of a platform user from the facts the platform already holds: the user's roles,
 * departments from the organisation sync, synced groups, and external identifiers (phone, email, employee id, SSO
 * identities). Login method never changes who the subject is.
 */
@Component
public class SubjectResolver {

    private final UserStore users;
    private final CompanyStore companies;
    private final OrgStore org;
    private final PermissionGroupStore groups;
    private final UserIdentityStore identities;

    public SubjectResolver(UserStore users, CompanyStore companies, OrgStore org, PermissionGroupStore groups,
                           UserIdentityStore identities) {
        this.users = users;
        this.companies = companies;
        this.org = org;
        this.groups = groups;
        this.identities = identities;
    }

    public Subject resolve(String userId) {
        return resolve(userId, null);
    }

    public Subject resolve(String userId, String agentId) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId is required");
        }
        User user = users.findById(userId).orElseThrow(() -> new NotFoundException("用户不存在：" + userId));
        String company = TenantContext.require();
        Set<String> roles = new LinkedHashSet<>(user.roles());
        companies.find(company).ifPresent(c -> {
            if (userId.equals(c.ownerUserId())) {
                roles.add("OWNER");
                roles.add("ADMIN");
            }
        });
        Set<String> departments = new LinkedHashSet<>();
        for (DepartmentMember member : org.memberships()) {
            if (userId.equals(member.userId())) {
                departments.add(member.departmentId());
            }
        }
        Set<String> groupIds = new LinkedHashSet<>();
        for (PermissionGroupMember member : groups.membersOf(userId)) {
            groupIds.add(member.groupId());
        }
        Map<String, String> externalIds = new LinkedHashMap<>();
        putIfPresent(externalIds, "phone", user.phone());
        putIfPresent(externalIds, "email", user.email());
        putIfPresent(externalIds, "employeeId", user.externalId());
        putIfPresent(externalIds, "username", user.username());
        for (UserIdentity identity : identities.listByUser(userId)) {
            putIfPresent(externalIds, identity.provider(), identity.externalId());
        }
        return new Subject(userId, roles, departments, groupIds, externalIds, agentId);
    }

    private static void putIfPresent(Map<String, String> ids, String key, String value) {
        if (key != null && value != null && !value.isBlank()) {
            ids.putIfAbsent(key, value);
        }
    }
}
