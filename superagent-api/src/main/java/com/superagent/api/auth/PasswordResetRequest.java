package com.superagent.api.auth;

/** Request body for {@code POST /api/v1/auth/password/reset}: the code proves the phone, then a new password. */
public record PasswordResetRequest(String phone, String code, String next) {
}
