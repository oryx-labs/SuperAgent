package com.superagent.companymcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;

/**
 * The OAuth app of one company MCP system (auth method {@code OAUTH}), kept in its configuration under
 * {@code "oauth"}; the client secret only ever encrypted ({@code clientSecretCipher}). Each employee signs in to the
 * system with this app on the Connectors page (docs/superagent-company-mcp.html §16.4).
 */
record CompanyMcpOAuthApp(String authorizeUrl, String tokenUrl, String clientId, String clientSecretCipher,
                          String scopes) {

    private static final ObjectMapper JSON = new ObjectMapper();
    static final String KEY = "oauth";

    /** Enough to send someone to sign in: where, and as which app. */
    boolean usable() {
        return notBlank(authorizeUrl) && notBlank(tokenUrl) && notBlank(clientId);
    }

    /** A different app or server: tokens people got from the old one must not be sent to this one. */
    boolean sameAppAs(CompanyMcpOAuthApp other) {
        return other != null && eq(authorizeUrl, other.authorizeUrl) && eq(tokenUrl, other.tokenUrl)
                && eq(clientId, other.clientId);
    }

    static CompanyMcpOAuthApp of(String config) {
        JsonNode node = tree(config).path(KEY);
        if (!node.isObject()) {
            return null;
        }
        return new CompanyMcpOAuthApp(text(node, "authorizeUrl"), text(node, "tokenUrl"), text(node, "clientId"),
                text(node, "clientSecretCipher"), text(node, "scopes"));
    }

    /** {@code config} with this app in place of whatever was there (null removes it). */
    static String into(String config, CompanyMcpOAuthApp app) {
        ObjectNode root = tree(config);
        if (app == null) {
            root.remove(KEY);
        } else {
            ObjectNode node = root.putObject(KEY);
            put(node, "authorizeUrl", app.authorizeUrl);
            put(node, "tokenUrl", app.tokenUrl);
            put(node, "clientId", app.clientId);
            put(node, "clientSecretCipher", app.clientSecretCipher);
            put(node, "scopes", app.scopes);
        }
        return root.isEmpty() ? null : root.toString();
    }

    /** {@code config} without the encrypted client secret (for export: a secret never leaves the company). */
    static String withoutSecret(String config) {
        ObjectNode root = tree(config);
        JsonNode node = root.path(KEY);
        if (node.isObject()) {
            ((ObjectNode) node).remove("clientSecretCipher");
        }
        return root.isEmpty() ? null : root.toString();
    }

    private static ObjectNode tree(String config) {
        if (config == null || config.isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            JsonNode node = JSON.readTree(config);
            return node.isObject() ? (ObjectNode) node : JSON.createObjectNode();
        } catch (IOException e) {
            throw new IllegalArgumentException("高级设置必须是 JSON 对象");
        }
    }

    private static void put(ObjectNode node, String key, String value) {
        if (notBlank(value)) {
            node.put(key, value);
        }
    }

    private static String text(JsonNode node, String key) {
        String v = node.path(key).asText("");
        return v.isBlank() ? null : v;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static boolean eq(String a, String b) {
        return (a == null ? "" : a).equals(b == null ? "" : b);
    }
}
