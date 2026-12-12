package com.superagent.api.invitation;

/** A new invitation: the one-time link is shown once, here. */
public record InvitationIssuedDto(String token, InvitationDto invitation) {
}
