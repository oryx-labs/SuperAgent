package com.superagent.web.invitation;

import com.superagent.api.ApiResponse;
import com.superagent.api.invitation.InvitationDto;
import com.superagent.api.invitation.InvitationIssuedDto;
import com.superagent.api.invitation.InvitationRequests;
import com.superagent.platform.invitation.InvitationService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Administrators invite people by link; the link carries a one-time token, never a password. */
@RestController
@RequestMapping("/api/v1/users/invitations")
public class InvitationController {

    private final InvitationService invitations;

    public InvitationController(InvitationService invitations) {
        this.invitations = invitations;
    }

    @GetMapping
    public ApiResponse<List<InvitationDto>> open() {
        return ApiResponse.ok(invitations.open());
    }

    /** The one-time link is in the answer; it is not stored anywhere and cannot be shown again. */
    @PostMapping
    public ApiResponse<InvitationIssuedDto> issue(@RequestBody InvitationRequests.Create request,
                                                  Authentication auth) {
        InvitationService.Issued issued = invitations.issue(auth == null ? null : auth.getName(), request);
        return ApiResponse.ok(new InvitationIssuedDto(issued.token(), issued.invitation()));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> revoke(@PathVariable String id, Authentication auth) {
        invitations.revoke(id, auth == null ? null : auth.getName());
        return ApiResponse.empty();
    }
}
