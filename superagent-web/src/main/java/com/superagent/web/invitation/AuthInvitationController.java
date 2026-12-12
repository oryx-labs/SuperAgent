package com.superagent.web.invitation;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.invitation.AcceptanceDto;
import com.superagent.api.invitation.InvitationRequests;
import com.superagent.platform.invitation.InvitationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The public side of an invitation: who it is for, then the account it makes. The token is the credential. */
@RestController
@RequestMapping(ApiPaths.AUTH_INVITATIONS)
public class AuthInvitationController {

    private final InvitationService invitations;

    public AuthInvitationController(InvitationService invitations) {
        this.invitations = invitations;
    }

    @GetMapping("/{token}")
    public ApiResponse<AcceptanceDto> peek(@PathVariable String token) {
        return ApiResponse.ok(invitations.peek(token));
    }

    @PostMapping("/accept")
    public ApiResponse<Void> accept(@RequestBody(required = false) InvitationRequests.Accept request) {
        invitations.accept(request == null ? null : request.token(), request == null ? null : request.password());
        return ApiResponse.empty();
    }
}
