package com.superagent.permission;

import com.superagent.core.permission.PermissionGroup;
import com.superagent.core.permission.PermissionGroupMember;
import com.superagent.core.permission.PermissionGroupSource;
import com.superagent.core.permission.PermissionGroupSourceStore;
import com.superagent.core.permission.PermissionGroupStore;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** SCIM group sync (LDAP uses the same reconcile step; the SCIM side is tested over a real HTTP stub). */
class ExternalGroupSyncTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private static final class Sources implements PermissionGroupSourceStore {
        final Map<String, PermissionGroupSource> rows = new LinkedHashMap<>();
        @Override public List<PermissionGroupSource> list() { return List.copyOf(rows.values()); }
        @Override public Optional<PermissionGroupSource> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public PermissionGroupSource save(PermissionGroupSource s) { rows.put(s.id(), s); return s; }
        @Override public void delete(String id) { rows.remove(id); }
        @Override public void markSync(String id, Instant at, String status, String error) {
            PermissionGroupSource s = rows.get(id);
            if (s != null) {
                rows.put(id, new PermissionGroupSource(s.id(), s.companyId(), s.kind(), s.enabled(), s.endpoint(),
                        s.configJson(), s.secretCipher(), s.syncMinutes(), at, status, error, s.updatedBy(),
                        s.updatedAt()));
            }
        }
    }

    private static final class Groups implements PermissionGroupStore {
        final Map<String, PermissionGroup> groups = new LinkedHashMap<>();
        final Map<String, Set<String>> members = new LinkedHashMap<>();
        @Override public List<PermissionGroup> groups() { return List.copyOf(groups.values()); }
        @Override public PermissionGroup saveGroup(PermissionGroup g) { groups.put(g.id(), g); return g; }
        @Override public void deleteGroup(String id) { groups.remove(id); members.remove(id); }
        @Override public List<PermissionGroupMember> membersOf(String userId) {
            return members.entrySet().stream().filter(e -> e.getValue().contains(userId))
                    .map(e -> new PermissionGroupMember("acme", e.getKey(), userId, NOW)).toList();
        }
        @Override public List<String> members(String groupId) { return List.copyOf(members.getOrDefault(groupId, Set.of())); }
        @Override public void replaceMembers(String groupId, Collection<String> userIds, Instant syncedAt) {
            members.put(groupId, new java.util.LinkedHashSet<>(userIds));
        }
    }

    private final Sources sources = new Sources();
    private final Groups groups = new Groups();
    private ExternalGroupSync sync;
    private final AtomicReference<String> scimReply = new AtomicReference<>("{}");
    private final AtomicReference<String> authHeader = new AtomicReference<>();
    private HttpServer server;

    @BeforeEach
    void setUp() throws Exception {
        TenantContext.set("acme");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/scim/v2/Groups", exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getRequestBody().readAllBytes();
            byte[] out = scimReply.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        UserStore users = mock(UserStore.class);
        when(users.listUsers()).thenReturn(List.of(user("u1", "alice", "alice@acme.test"),
                user("u2", "bob", "bob@acme.test")));
        PermissionService permissions = new PermissionService(new ResourceTypeRegistry(), new PermissionRuleStore() {
            @Override public List<PermissionRule> list() { return List.of(); }
            @Override public Optional<PermissionRule> find(String id) { return Optional.empty(); }
            @Override public PermissionRule save(PermissionRule r) { return r; }
            @Override public void delete(String id) { }
        }, new PermissionProviderStore() {
            @Override public Optional<PermissionProviderConfig> find() { return Optional.empty(); }
            @Override public PermissionProviderConfig save(PermissionProviderConfig c) { return c; }
        });
        sync = new ExternalGroupSync(sources, groups, permissions, users);
        SecretCipher cipher = mock(SecretCipher.class);
        when(cipher.encrypt("tok")).thenReturn("c:tok");
        when(cipher.decrypt("c:tok")).thenReturn("tok");
        sync.setCipher(cipher);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        TenantContext.clear();
    }

    private static User user(String id, String username, String email) {
        return new User(id, username, username, Set.of("USER"), true, null, email, null, UserSource.LOCAL, NOW, NOW);
    }

    private String saveScimSource() {
        return sync.save("corp", new ExternalGroupSync.SourceInput("SCIM", true, url(), "{\"allowPrivate\":true}",
                "tok", 60), "root").id();
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/scim/v2";
    }

    @Test
    void scimGroupsBecomePermissionGroupsWithTheirMembersAndDisappearedOnesAreRemoved() {
        saveScimSource();
        scimReply.set("{\"totalResults\":2,\"Resources\":["
                + "{\"id\":\"g1\",\"displayName\":\"销售\",\"members\":[{\"value\":\"alice\"},{\"value\":\"bob@acme.test\"}]},"
                + "{\"externalId\":\"eng\",\"displayName\":\"研发\",\"members\":[{\"value\":\"u2\"},{\"value\":\"ghost\"}]}]}");
        var result = sync.sync("corp");
        assertThat(result.groups()).isEqualTo(2);
        assertThat(result.members()).isEqualTo(3); // the unknown member is left out
        assertThat(authHeader.get()).isEqualTo("Bearer tok");
        assertThat(sources.find("corp").orElseThrow().lastStatus()).isEqualTo("ok");

        Map<String, PermissionGroup> byExternal = new LinkedHashMap<>();
        groups.groups().forEach(g -> byExternal.put(g.externalId(), g));
        PermissionGroup sales = byExternal.get("g1");
        assertThat(sales.source()).isEqualTo("scim:corp");
        assertThat(sales.name()).isEqualTo("销售");
        assertThat(groups.members(sales.id())).containsExactlyInAnyOrder("u1", "u2");
        PermissionGroup eng = byExternal.get("eng");
        assertThat(eng.name()).isEqualTo("研发");
        assertThat(groups.members(eng.id())).containsExactly("u2");

        // The directory drops sales: the next sync removes it, and eng's members follow the directory.
        scimReply.set("{\"totalResults\":1,\"Resources\":[{\"externalId\":\"eng\",\"displayName\":\"研发 v2\","
                + "\"members\":[{\"value\":\"u1\"}]}]}");
        sync.sync("corp");
        assertThat(groups.groups()).extracting(PermissionGroup::externalId).containsExactly("eng");
        assertThat(groups.members(eng.id())).containsExactly("u1");
        assertThat(groups.groups().get(0).name()).isEqualTo("研发 v2");
    }

    @Test
    void aFailedSyncIsRecordedOnTheSource() {
        saveScimSource();
        scimReply.set("not json");
        assertThatThrownBy(() -> sync.sync("corp")).isInstanceOf(IllegalStateException.class);
        assertThat(sources.find("corp").orElseThrow().lastStatus()).isEqualTo("error");
        assertThat(sources.find("corp").orElseThrow().lastError()).isNotBlank();
    }

    @Test
    void ldapMemberDnsReduceToTheKeyToLookUp() {
        List<String> attrs = List.of("uid", "sAMAccountName", "mail", "cn");
        assertThat(ExternalGroupSync.ldapMemberKey("uid=alice,ou=people,dc=acme,dc=com", attrs)).isEqualTo("alice");
        assertThat(ExternalGroupSync.ldapMemberKey("CN=Bob,OU=Staff,DC=acme", attrs)).isEqualTo("Bob");
        assertThat(ExternalGroupSync.ldapMemberKey("carol", attrs)).isEqualTo("carol");
        assertThat(ExternalGroupSync.ldapMemberKey("member=dn", attrs)).isEmpty();
    }

    @Test
    void sourcesAreValidated() {
        assertThatThrownBy(() -> sync.save("Bad Id", new ExternalGroupSync.SourceInput("SCIM", true, url(),
                null, null, 60), "root")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sync.save("corp", new ExternalGroupSync.SourceInput("SCIM", true,
                url(), null, null, 60), "root")).as("plain http needs allowPrivate")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sync.save("corp", new ExternalGroupSync.SourceInput("LDAP", true,
                "ldaps://127.0.0.1:636", "{\"baseDn\":\"ou=groups,dc=acme\"}", null, 60), "root"))
                .as("LDAP needs baseDn").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sync.save("corp", new ExternalGroupSync.SourceInput("LDAP", true,
                "ldap://127.0.0.1:389", "{\"baseDn\":\"ou=groups,dc=acme\"}", null, 60),
                "root")).as("plain ldap needs allowPrivate").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sync.save("corp", new ExternalGroupSync.SourceInput("LDAP", true,
                "ldaps://127.0.0.1:636", "{\"baseDn\":\"ou=groups,dc=acme\"}", null, 60), "root"))
                .as("an internal address needs allowPrivate").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExternalGroupSync.ldapTarget("ldap://169.254.169.254:389", true)).isInstanceOf(
                IllegalArgumentException.class); // link-local stays refused even when internal ones are allowed
        assertThat(sync.save("corp", new ExternalGroupSync.SourceInput("LDAP", true, "ldap://127.0.0.1:389",
                "{\"baseDn\":\"ou=groups,dc=acme,dc=com\",\"allowPrivate\":true}", null, 120), "root").kind())
                .isEqualTo("LDAP");
    }
}
