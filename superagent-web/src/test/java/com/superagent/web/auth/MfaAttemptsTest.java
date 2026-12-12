package com.superagent.web.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Second-factor attempts are counted per person, not per session: five wrong codes lock that person's factor. */
class MfaAttemptsTest {

    private final MfaAttempts attempts = new MfaAttempts();

    @Test
    void fiveFailuresLockThatPersonInThatCompanyOnly() {
        for (int i = 0; i < MfaAttempts.MAX_FAILURES - 1; i++) {
            attempts.failed("acme", "u1");
        }
        assertThat(attempts.locked("acme", "u1")).isFalse();

        attempts.failed("acme", "u1");
        assertThat(attempts.locked("acme", "u1")).isTrue();
        assertThat(attempts.locked("acme", "u2")).isFalse();
        assertThat(attempts.locked("other", "u1")).isFalse();
    }

    @Test
    void onlyAGoodCodeClearsTheCount() {
        for (int i = 0; i < MfaAttempts.MAX_FAILURES; i++) {
            attempts.failed("acme", "u1");
        }
        assertThat(attempts.locked("acme", "u1")).isTrue();

        attempts.succeeded("acme", "u1");
        assertThat(attempts.locked("acme", "u1")).isFalse();
    }
}
