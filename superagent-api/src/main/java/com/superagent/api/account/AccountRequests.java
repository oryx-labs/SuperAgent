package com.superagent.api.account;

import java.util.List;

/** What a signed-in user sends to change their own account. */
public final class AccountRequests {

    public record ChangePassword(String current, String next) {
    }

    /** {@code data}: the image, base64 (PNG, JPEG, GIF or WebP, at most 1 MB). */
    public record SetAvatar(String data) {
    }

    /** A new token: which scopes it may use (mcp, api), and how many days it lasts (default 90, at most 365). */
    public record NewToken(List<String> scopes, Integer expiresInDays) {
    }

    private AccountRequests() {
    }
}
