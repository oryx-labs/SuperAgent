package com.superagent.api.mfa;

/** The secret to add to an authenticator app (shown once), and the otpauth URI for a QR code. */
public record MfaEnrollmentDto(String secret, String otpauthUri) {
}
