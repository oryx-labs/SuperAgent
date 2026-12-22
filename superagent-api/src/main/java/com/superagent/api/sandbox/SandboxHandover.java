package com.superagent.api.sandbox;

/** Who a sandbox is handed to: {@code kind} ({@code personal} or {@code project}) and the new owner's id. */
public record SandboxHandover(String kind, String ownerId) {
}
