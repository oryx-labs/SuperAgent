package com.superagent.api.worker;

/** A registration token just made, with its plaintext: shown this once, never again. */
public record NewRegistrationTokenDto(String id, String name, String token) {
}
