package com.superagent.api.mfa;

/** Bodies for two-step verification. */
public final class MfaRequests {

    public record Code(String code) {
    }

    private MfaRequests() {
    }
}
