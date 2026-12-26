package com.superagent.web.apitoken;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.apitoken.ApiTokenDto;
import com.superagent.core.apitoken.ApiToken;
import com.superagent.core.user.UserStore;
import com.superagent.platform.apitoken.ApiTokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Open API tokens for external callers: the company's tokens, issuing one (the plaintext is shown once, only its
 * hash is kept), revoking one. Admin-only via {@code SecurityConfig} ({@code /api/v1/admin/**}). Tenant comes from
 * the authenticated {@code TenantContext}.
 */
@RestController
public class ApiTokenController {

    private final ApiTokenService tokens;
    private UserStore users; // optional: only to put a readable name beside the bound user's id

    public ApiTokenController(ApiTokenService tokens) {
        this.tokens = tokens;
    }

    @Autowired(required = false)
    void setUsers(UserStore users) {
        this.users = users;
    }

    @GetMapping(ApiPaths.ADMIN_API_TOKENS)
    public ApiResponse<List<ApiTokenDto.View>> list() {
        return ApiResponse.ok(tokens.list().stream().map(this::view).toList());
    }

    @PostMapping(ApiPaths.ADMIN_API_TOKENS)
    public ApiResponse<ApiTokenDto.Created> create(@RequestBody ApiTokenDto.CreateRequest request, Authentication auth) {
        ApiTokenService.Issued issued = tokens.issue(request.name(), request.userId(), request.expiresAt(), actor(auth));
        return ApiResponse.ok(new ApiTokenDto.Created(view(issued.token()), issued.plaintext()));
    }

    @PostMapping(ApiPaths.ADMIN_API_TOKENS + "/{id}/revoke")
    public ApiResponse<ApiTokenDto.View> revoke(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(view(tokens.revoke(id, actor(auth))));
    }

    private ApiTokenDto.View view(ApiToken t) {
        return new ApiTokenDto.View(t.id(), t.name(), t.prefix(), t.userId(), nameOf(t.userId()), tokens.status(t),
                t.createdAt(), t.lastUsedAt(), t.expiresAt(), t.revokedAt());
    }

    private static String actor(Authentication auth) {
        return auth == null ? null : auth.getName();
    }

    /** The bound user's display name (username when they have none); null when the lookup fails or the user is gone. */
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
