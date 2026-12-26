package com.superagent.api.mfa;

/**
 * Whether this person has a second factor, whether an enrollment was started but not confirmed, and whether the
 * company requires everyone to have one (then it can't be turned off here).
 */
public record MfaStatusDto(boolean enabled, boolean pending, boolean required) {

    public MfaStatusDto(boolean enabled, boolean pending) {
        this(enabled, pending, false);
    }
}
