package com.superagent.web.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Five failures within the window lock that account; a good sign-in clears everything. */
class LoginAttemptsTest {

    private final LoginAttempts attempts = new LoginAttempts();

    @Test
    void fiveFailuresLockTheAccountInThatCompanyOnly() {
        for (int i = 0; i < LoginAttempts.MAX_FAILURES - 1; i++) {
            attempts.failed("acme", "ada");
        }
        assertThat(attempts.locked("acme", "ada")).isFalse();

        attempts.failed("acme", "ada");
        assertThat(attempts.locked("acme", "ada")).isTrue();
        assertThat(attempts.locked("other", "ada")).isFalse(); // usernames are only unique within a company
    }

    @Test
    void aSuccessfulSignInClearsTheFailures() {
        for (int i = 0; i < LoginAttempts.MAX_FAILURES; i++) {
            attempts.failed("acme", "ada");
        }
        assertThat(attempts.locked("acme", "ada")).isTrue();

        attempts.succeeded("acme", "ada");
        assertThat(attempts.locked("acme", "ada")).isFalse();
    }
}
