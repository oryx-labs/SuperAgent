package com.superagent.api.worker;

/** A new name for a registration token, and whether it's enabled (null on create: enabled). */
public record RegistrationTokenRequest(String name, Boolean disabled) {
}
