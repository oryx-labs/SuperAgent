package com.superagent.api.invitation;

import java.time.Instant;

/** An open invitation as administrators see it: who it is for and when it lapses; never the token. */
public record InvitationDto(String id, String username, String displayName, String phone, Instant createdAt,
                            Instant expiresAt) {
}
