package com.superagent.api.invitation;

import java.util.List;

/** Bodies for invitations. */
public final class InvitationRequests {

    /** A new invitation: the account it will make. */
    public record Create(String username, String displayName, String phone, List<String> roles) {
    }

    /** Accepting one: the one-time token and the password the person chooses. */
    public record Accept(String token, String password) {
    }

    private InvitationRequests() {
    }
}
