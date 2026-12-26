package com.superagent.api.worker;

/** A personal Worker token just made, with its plaintext: shown this once, never again. */
public record NewPersonalWorkerTokenDto(String id, String name, String token) {
}
