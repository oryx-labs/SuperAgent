package com.superagent.api.org;

/**
 * The company's owner (super administrator): who it is, and whether the caller is that person — only the owner
 * sees the transfer controls.
 */
public record OrgOwnerDto(String userId, String name, boolean mine) {
}
