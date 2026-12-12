package com.superagent.api.sso;

/** A sign-in method the company offers besides password and phone. */
public record SsoProviderDto(String provider, String label) {
}
