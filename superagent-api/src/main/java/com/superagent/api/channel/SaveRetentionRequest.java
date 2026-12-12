package com.superagent.api.channel;

/** How many days received messages are kept; administrators set it per company. */
public record SaveRetentionRequest(Integer days) {
}
