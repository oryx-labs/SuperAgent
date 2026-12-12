package com.superagent.api.mfa;

/** Whether this person has a second factor, and whether an enrollment was started but not confirmed. */
public record MfaStatusDto(boolean enabled, boolean pending) {
}
