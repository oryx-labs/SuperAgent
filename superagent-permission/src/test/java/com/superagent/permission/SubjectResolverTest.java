package com.superagent.permission;

import com.superagent.core.error.NotFoundException;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.permission.PermissionGroupMember;
import com.superagent.core.permission.PermissionGroupStore;
import com.superagent.core.permission.Subject;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserIdentity;
import com.superagent.core.user.UserIdentityStore;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The subject is built from the platform's own facts: roles, owner, departments, groups, identities. */
class SubjectResolverTest {

    private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

    private final UserStore users = mock(UserStore.class);
    private final CompanyStore companies = mock(CompanyStore.class);
    private final OrgStore org = mock(OrgStore.class);
    private final PermissionGroupStore groups = mock(PermissionGroupStore.class);
    private final UserIdentityStore identities = mock(UserIdentityStore.class);
    private final SubjectResolver resolver = new SubjectResolver(users, companies, org, groups, identities);

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static User user(String id, Set<String> roles) {
        return new User(id, "alice", "Alice", roles, true, null, "+8613800000000", "E001", UserSource.LOCAL,
                NOW, NOW, false, null, null, "alice@acme.test");
    }

    @Test
    void buildsTheSubjectFromUserOrganisationGroupsAndIdentities() {
        when(users.findById("u1")).thenReturn(Optional.of(user("u1", Set.of("USER"))));
        when(companies.find("acme")).thenReturn(Optional.of(new Company("acme", "Acme", true, null, null, null,
                null, "u1", NOW, NOW)));
        when(org.memberships()).thenReturn(List.of(
                new DepartmentMember("u1", "d1", true, "Engineer"),
                new DepartmentMember("u2", "d2", true, null),
                new DepartmentMember("u1", "d3", false, null)));
        when(groups.membersOf("u1")).thenReturn(List.of(new PermissionGroupMember("acme", "g1", "u1", NOW)));
        when(identities.listByUser("u1")).thenReturn(List.of(
                new UserIdentity("u1", "oidc", "sub-123", null, NOW, NOW),
                new UserIdentity("u1", "feishu", "ou_123", null, NOW, NOW)));

        Subject s = resolver.resolve("u1", "a1");
        assertThat(s.userId()).isEqualTo("u1");
        assertThat(s.agentId()).isEqualTo("a1");
        assertThat(s.roles()).containsExactlyInAnyOrder("USER", "OWNER", "ADMIN");
        assertThat(s.departments()).containsExactlyInAnyOrder("d1", "d3");
        assertThat(s.groups()).containsExactly("g1");
        assertThat(s.externalIds()).containsEntry("phone", "+8613800000000")
                .containsEntry("email", "alice@acme.test")
                .containsEntry("employeeId", "E001")
                .containsEntry("username", "alice")
                .containsEntry("oidc", "sub-123")
                .containsEntry("feishu", "ou_123");
    }

    @Test
    void aNonOwnerKeepsOnlyTheirRolesAndAMissingUserFails() {
        when(users.findById("u2")).thenReturn(Optional.of(user("u2", Set.of("USER"))));
        when(companies.find("acme")).thenReturn(Optional.of(new Company("acme", "Acme", true, null, null, null,
                null, "u1", NOW, NOW)));
        when(org.memberships()).thenReturn(List.of());
        when(groups.membersOf("u2")).thenReturn(List.of());
        when(identities.listByUser("u2")).thenReturn(List.of());

        Subject s = resolver.resolve("u2");
        assertThat(s.roles()).containsExactly("USER");
        assertThat(s.departments()).isEmpty();
        assertThat(s.groups()).isEmpty();
        assertThat(s.agentId()).isNull();

        when(users.findById("ghost")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> resolver.resolve("ghost")).isInstanceOf(NotFoundException.class);
    }
}
