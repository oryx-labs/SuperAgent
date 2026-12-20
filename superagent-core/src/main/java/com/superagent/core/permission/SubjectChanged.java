package com.superagent.core.permission;

/**
 * Something the permission subject of a user is built from changed: account status, roles or ownership, department,
 * phone / email / username, an SSO binding or synced groups. {@code userId} null means many people at once (an
 * organisation sync). Listeners drop what they cached about the company's decisions.
 */
public record SubjectChanged(String companyId, String userId, String what) {
}
