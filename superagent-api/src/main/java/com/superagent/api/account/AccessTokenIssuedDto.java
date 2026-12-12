package com.superagent.api.account;

/** A freshly issued token: the secret is shown once, next to the row it belongs to. */
public record AccessTokenIssuedDto(String token, AccessTokenDto details) {
}
