package com.superagent.api.channel;

/** An employee authorizes sending as themselves on one channel; the token is encrypted at rest. */
public record SaveEmployeeIdentityRequest(String owner, String channel, String externalId, String token) {
}
