package com.superagent.web.settings;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.gateway.GatewayKeysDtos;
import com.superagent.core.gateway.GatewayUserKey;
import com.superagent.core.user.UserStore;
import com.superagent.gateway.GatewayUserKeys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Internal gateway keys of the company's people: who holds one, rotate (the new plaintext is shown once), revoke.
 * Admin-only via {@code SecurityConfig} ({@code /api/v1/settings/**}). Tenant comes from the authenticated
 * {@code TenantContext}.
 */
@RestController
public class GatewayKeysController {

    private final GatewayUserKeys keys;
    private UserStore users; // optional: only to put a readable name beside the person's id

    public GatewayKeysController(GatewayUserKeys keys) {
        this.keys = keys;
    }

    @Autowired(required = false)
    void setUsers(UserStore users) {
        this.users = users;
    }

    @GetMapping(ApiPaths.SETTINGS_GATEWAY_KEYS)
    public ApiResponse<GatewayKeysDtos.ListView> list() {
        List<GatewayKeysDtos.KeyView> active = keys.activeKeys().stream().map(this::view).toList();
        return ApiResponse.ok(new GatewayKeysDtos.ListView(active));
    }

    /** Replaces the person's key (issuing one if they had none); running tokens of theirs end with the old one. */
    @PostMapping(ApiPaths.SETTINGS_GATEWAY_KEYS + "/{userId}/rotate")
    public ApiResponse<GatewayKeysDtos.Issued> rotate(@PathVariable String userId, Authentication auth) {
        GatewayUserKeys.Issued issued = keys.rotate(userId, actor(auth));
        return ApiResponse.ok(new GatewayKeysDtos.Issued(issued.key().userId(), nameOf(issued.key().userId()),
                issued.key().id(), issued.plaintext(), issued.key().createdAt()));
    }

    /** Revokes the person's key; their running tokens end with it. */
    @PostMapping(ApiPaths.SETTINGS_GATEWAY_KEYS + "/{userId}/revoke")
    public ApiResponse<Void> revoke(@PathVariable String userId, Authentication auth) {
        keys.revoke(userId, actor(auth));
        return ApiResponse.empty();
    }

    private static String actor(Authentication auth) {
        return auth == null ? null : auth.getName();
    }

    private GatewayKeysDtos.KeyView view(GatewayUserKey k) {
        return new GatewayKeysDtos.KeyView(k.userId(), nameOf(k.userId()), k.id(), k.createdAt(), k.lastUsedAt());
    }

    /** The person's display name (username when they have none); null when the lookup fails or the user is gone. */
    private String nameOf(String userId) {
        if (users == null || userId == null || userId.isBlank()) {
            return null;
        }
        try {
            return users.findById(userId).map(u -> u.displayName() == null || u.displayName().isBlank()
                    ? u.username() : u.displayName()).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
