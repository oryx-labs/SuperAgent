package com.superagent.api.settings;

/** A single configurable credential field for an SMS provider. */
public record SmsFieldDto(String id, String label, String placeholder, boolean secret, boolean required) {
}
