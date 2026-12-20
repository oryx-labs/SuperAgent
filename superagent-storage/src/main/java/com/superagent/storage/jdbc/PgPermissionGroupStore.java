package com.superagent.storage.jdbc;

import com.superagent.core.permission.PermissionGroup;
import com.superagent.core.permission.PermissionGroupMember;
import com.superagent.core.permission.PermissionGroupStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

/** Synced external groups and their members. */
public class PgPermissionGroupStore implements PermissionGroupStore {

    private final JdbcTemplate jdbc;

    public PgPermissionGroupStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<PermissionGroup> groupMapper = (rs, n) -> new PermissionGroup(
            rs.getString("id"), rs.getString("company_id"), rs.getString("source"), rs.getString("external_id"),
            rs.getString("name"), PgTime.instant(rs, "synced_at"));

    private final RowMapper<PermissionGroupMember> memberMapper = (rs, n) -> new PermissionGroupMember(
            rs.getString("company_id"), rs.getString("group_id"), rs.getString("user_id"),
            PgTime.instant(rs, "synced_at"));

    @Override
    public List<PermissionGroup> groups() {
        return jdbc.query("SELECT * FROM permission_group WHERE company_id = ? ORDER BY name, id", groupMapper,
                TenantSchema.company());
    }

    @Override
    public PermissionGroup saveGroup(PermissionGroup g) {
        String company = TenantSchema.company();
        Instant at = g.syncedAt() == null ? Instant.now() : g.syncedAt();
        jdbc.update("""
                INSERT INTO permission_group (company_id, id, source, external_id, name, synced_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET source = EXCLUDED.source,
                  external_id = EXCLUDED.external_id, name = EXCLUDED.name, synced_at = EXCLUDED.synced_at
                """, company, g.id(), g.source(), g.externalId(), g.name(), PgTime.ts(at));
        return new PermissionGroup(g.id(), company, g.source(), g.externalId(), g.name(), at);
    }

    @Override
    public void deleteGroup(String id) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM permission_group_member WHERE company_id = ? AND group_id = ?", company, id);
        jdbc.update("DELETE FROM permission_group WHERE company_id = ? AND id = ?", company, id);
    }

    @Override
    public List<PermissionGroupMember> membersOf(String userId) {
        return jdbc.query("SELECT * FROM permission_group_member WHERE company_id = ? AND user_id = ? "
                + "ORDER BY group_id", memberMapper, TenantSchema.company(), userId);
    }

    @Override
    public List<String> members(String groupId) {
        return jdbc.queryForList("SELECT user_id FROM permission_group_member WHERE company_id = ? AND group_id = ? "
                + "ORDER BY user_id", String.class, TenantSchema.company(), groupId);
    }

    @Override
    public void replaceMembers(String groupId, Collection<String> userIds, Instant syncedAt) {
        String company = TenantSchema.company();
        Instant at = syncedAt == null ? Instant.now() : syncedAt;
        jdbc.update("DELETE FROM permission_group_member WHERE company_id = ? AND group_id = ?", company, groupId);
        if (userIds == null) {
            return;
        }
        for (String userId : new LinkedHashSet<>(userIds)) {
            jdbc.update("INSERT INTO permission_group_member (company_id, group_id, user_id, synced_at) "
                    + "VALUES (?, ?, ?, ?)", company, groupId, userId, PgTime.ts(at));
        }
    }
}
