package com.superagent.permission;

import com.superagent.core.permission.PermissionGroup;
import com.superagent.core.permission.PermissionGroupMember;
import com.superagent.core.permission.PermissionGroupStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.SsoGroupsReported;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Groups and roles a company's identity provider vouches for at sign-in (an OIDC {@code groups} / {@code roles}
 * claim) become the person's permission groups for that source. Each sign-in replaces what that source said about
 * them before; other sources' groups are left alone. A group is identified by source + external name, so the same
 * name from two identity providers stays two groups.
 */
@Component
public class SsoGroupSync {

    static final int MAX_GROUPS = 200;
    static final int MAX_NAME = 255;

    private final PermissionGroupStore groups;
    private final PermissionService permissions;

    public SsoGroupSync(PermissionGroupStore groups, PermissionService permissions) {
        this.groups = groups;
        this.permissions = permissions;
    }

    @EventListener
    public void onReported(SsoGroupsReported reported) {
        TenantContext.run(reported.companyId(), () -> sync("sso:" + reported.provider(), reported.userId(),
                reported.groups()));
    }

    /** Records {@code names} as everything {@code source} says {@code userId} belongs to now. */
    public void sync(String source, String userId, Collection<String> names) {
        String company = TenantContext.require();
        Set<String> wanted = new LinkedHashSet<>();
        if (names != null) {
            for (String n : names) {
                if (n != null && !n.isBlank() && n.strip().length() <= MAX_NAME && wanted.size() < MAX_GROUPS) {
                    wanted.add(n.strip());
                }
            }
        }
        Instant now = Instant.now();
        Map<String, PermissionGroup> bySource = groups.groups().stream()
                .filter(g -> source.equals(g.source()))
                .collect(Collectors.toMap(PermissionGroup::externalId, g -> g, (a, b) -> a));
        Set<String> mine = groups.membersOf(userId).stream().map(PermissionGroupMember::groupId)
                .collect(Collectors.toCollection(HashSet::new));
        boolean changed = false;
        for (String name : wanted) {
            PermissionGroup g = bySource.get(name);
            if (g == null) {
                g = groups.saveGroup(new PermissionGroup(groupId(source, name), company, source, name, name, now));
                bySource.put(name, g);
            }
            if (!mine.contains(g.id())) {
                Set<String> members = membersOf(g.id(), userId, true);
                groups.replaceMembers(g.id(), members, now);
                changed = true;
            }
        }
        for (PermissionGroup g : bySource.values()) {
            if (!wanted.contains(g.externalId()) && mine.contains(g.id())) {
                groups.replaceMembers(g.id(), membersOf(g.id(), userId, false), now);
                changed = true;
            }
        }
        if (changed) {
            permissions.invalidate(company);
        }
    }

    /** The group's members with {@code userId} added or removed. */
    private Set<String> membersOf(String groupId, String userId, boolean include) {
        Set<String> members = new LinkedHashSet<>(groups.members(groupId));
        if (include) {
            members.add(userId);
        } else {
            members.remove(userId);
        }
        return members;
    }

    /** A stable id for the group: the same source and name always map to the same group in a company. */
    static String groupId(String source, String name) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((source + "\u0000" + name).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("g_");
            for (int i = 0; i < 12; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

}
