package com.superagent.api.invitation;

/** What the accept page may show about an invitation before the person sets a password. */
public record AcceptanceDto(String company, String username, String displayName) {
}
