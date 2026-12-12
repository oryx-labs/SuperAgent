package com.superagent.web.account;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.account.AccessTokenDto;
import com.superagent.api.account.AccessTokenIssuedDto;
import com.superagent.api.account.AccountRequests;
import com.superagent.api.account.SessionDto;
import com.superagent.platform.token.ApiTokenService;
import com.superagent.platform.user.AccountService;
import com.superagent.web.auth.SessionService;
import jakarta.servlet.http.HttpServletRequest;
import com.superagent.platform.user.UserNotFoundException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** The signed-in user's own avatar and password; avatars are readable by every signed-in user. */
@RestController
public class AccountController {

    private final AccountService account;
    private final ApiTokenService tokens;
    private final SessionService sessions;

    public AccountController(AccountService account, ApiTokenService tokens, SessionService sessions) {
        this.account = account;
        this.tokens = tokens;
        this.sessions = sessions;
    }

    /** Where this person is signed in: device, address, when; the request's own session is marked. */
    @GetMapping(ApiPaths.ACCOUNT + "/sessions")
    public ApiResponse<java.util.List<SessionDto>> sessions(HttpServletRequest request, Authentication auth) {
        jakarta.servlet.http.HttpSession session = request.getSession(false);
        return ApiResponse.ok(sessions.list(auth.getName(), session == null ? null : session.getId()));
    }

    @DeleteMapping(ApiPaths.ACCOUNT + "/sessions/{id}")
    public ApiResponse<Void> revokeSession(@PathVariable String id, Authentication auth) {
        sessions.revoke(auth.getName(), id);
        return ApiResponse.empty();
    }

    /** Signs out every other device; this one stays. */
    @PostMapping(ApiPaths.ACCOUNT + "/sessions/revoke-others")
    public ApiResponse<Void> revokeOtherSessions(HttpServletRequest request, Authentication auth) {
        jakarta.servlet.http.HttpSession session = request.getSession(false);
        sessions.revokeOthers(auth.getName(), session == null ? null : session.getId());
        return ApiResponse.empty();
    }

    /** The caller's own tokens: what each is, when it expires, when it was last used. Never the secret. */
    @GetMapping(ApiPaths.ACCOUNT + "/tokens")
    public ApiResponse<java.util.List<AccessTokenDto>> tokens(Authentication auth) {
        return ApiResponse.ok(tokens.list(auth.getName()));
    }

    /** Issues a token; the secret in the response is the only time it is shown. */
    @PostMapping(ApiPaths.ACCOUNT + "/tokens")
    public ApiResponse<AccessTokenIssuedDto> issueToken(@RequestBody(required = false) AccountRequests.NewToken request,
                                                        Authentication auth) {
        ApiTokenService.Issued issued = tokens.issue(auth.getName(),
                request == null ? null : request.scopes(), request == null ? null : request.expiresInDays(),
                auth.getName());
        return ApiResponse.ok(new AccessTokenIssuedDto(issued.plaintext(), issued.token()));
    }

    @DeleteMapping(ApiPaths.ACCOUNT + "/tokens/{id}")
    public ApiResponse<Void> revokeToken(@PathVariable String id, Authentication auth) {
        tokens.revoke(id, auth.getName(), auth.getName());
        return ApiResponse.empty();
    }

    @PutMapping(ApiPaths.ACCOUNT + "/password")
    public ApiResponse<Void> changePassword(@RequestBody AccountRequests.ChangePassword request, Authentication auth) {
        account.changePassword(auth.getName(), request.current(), request.next());
        return ApiResponse.empty();
    }

    /** Returns the new avatar version. */
    @PutMapping(ApiPaths.ACCOUNT + "/avatar")
    public ApiResponse<Long> setAvatar(@RequestBody AccountRequests.SetAvatar request, Authentication auth) {
        return ApiResponse.ok(account.setAvatar(auth.getName(), request.data()));
    }

    @DeleteMapping(ApiPaths.ACCOUNT + "/avatar")
    public ApiResponse<Void> removeAvatar(Authentication auth) {
        account.removeAvatar(auth.getName());
        return ApiResponse.empty();
    }

    /** username → avatar version, for everyone who has one. */
    @GetMapping(ApiPaths.AVATARS)
    public ApiResponse<Map<String, Long>> versions() {
        return ApiResponse.ok(account.avatarVersions());
    }

    /** Clients ask with {@code ?v=<version>}, so the long private cache never shows a stale picture. */
    @GetMapping(ApiPaths.AVATARS + "/{username}")
    public ResponseEntity<byte[]> avatar(@PathVariable String username) {
        return account.avatar(username).orElseThrow(() -> new UserNotFoundException(username)).toResponse();
    }
}
