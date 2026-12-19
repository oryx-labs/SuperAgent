package com.superagent.web.settings;

import com.superagent.api.gateway.GatewayKeysDtos;
import com.superagent.core.gateway.GatewayUserKey;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.gateway.GatewayUserKeys;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The admin API lists, rotates and revokes people's internal gateway keys; never exposes a stored secret. */
class GatewayKeysControllerTest {

    private static final Instant T0 = Instant.parse("2026-12-18T00:00:00Z");

    @Test
    void listsActiveRotatesReturningTheSecretOnceAndRevokesAsTheSignedInAdmin() {
        GatewayUserKeys keys = mock(GatewayUserKeys.class);
        GatewayKeysController controller = new GatewayKeysController(keys);
        UserStore users = mock(UserStore.class);
        when(users.findById("alice")).thenReturn(Optional.of(user("alice", "alice", "Alice Liu")));
        when(users.findById("bob")).thenReturn(Optional.of(user("bob", "bob", " ")));
        controller.setUsers(users);
        var auth = new UsernamePasswordAuthenticationToken("admin-1", null);

        GatewayUserKey alice = new GatewayUserKey("k1", "alice", "h1", T0, null, null, null);
        GatewayUserKey bob = new GatewayUserKey("k2", "bob", "h2", T0, null, null, null);
        GatewayUserKey gone = new GatewayUserKey("k3", "deleted-user", "h3", T0, null, null, null);
        when(keys.activeKeys()).thenReturn(List.of(alice, bob, gone));
        assertThat(controller.list().data().active()).containsExactly(
                new GatewayKeysDtos.KeyView("alice", "Alice Liu", "k1", T0, null),
                new GatewayKeysDtos.KeyView("bob", "bob", "k2", T0, null),
                new GatewayKeysDtos.KeyView("deleted-user", null, "k3", T0, null));

        when(keys.rotate("alice", "admin-1"))
                .thenReturn(new GatewayUserKeys.Issued("sa_gk_new", new GatewayUserKey("k4", "alice", "h4", T0, null, null, null)));
        GatewayKeysDtos.Issued issued = controller.rotate("alice", auth).data();
        assertThat(issued).isEqualTo(new GatewayKeysDtos.Issued("alice", "Alice Liu", "k4", "sa_gk_new", T0));

        controller.revoke("alice", auth);
        verify(keys).revoke("alice", "admin-1");
    }

    @Test
    void listWorksWithoutAUserStore() {
        GatewayUserKeys keys = mock(GatewayUserKeys.class);
        GatewayKeysController controller = new GatewayKeysController(keys);
        when(keys.activeKeys()).thenReturn(List.of(new GatewayUserKey("k1", "alice", "h1", T0, null, null, null)));
        assertThat(controller.list().data().active())
                .containsExactly(new GatewayKeysDtos.KeyView("alice", null, "k1", T0, null));
    }

    private static User user(String id, String username, String displayName) {
        return new User(id, username, displayName, Set.of("USER"), true, null, null, null, null, T0, T0);
    }
}
