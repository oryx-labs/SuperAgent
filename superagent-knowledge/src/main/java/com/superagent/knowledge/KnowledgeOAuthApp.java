package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;

/**
 * The OAuth app of one knowledge base, kept in its configuration under {@code "oauth"}; the client secret only ever
 * encrypted ({@code clientSecretCipher}).
 */
record KnowledgeOAuthApp(String authorizeUrl, String tokenUrl, String clientId, String clientSecretCipher,
                         String scopes) {

    private static final ObjectMapper JSON = new ObjectMapper();
    static final String KEY = "oauth";

    /** Enough to send someone to sign in: where, and as which app. */
    boolean usable() {
        return notBlank(authorizeUrl) && notBlank(tokenUrl) && notBlank(clientId);
    }

    /** A different app or server: tokens people got from the old one must not be sent to this one. */
    boolean sameAppAs(KnowledgeOAuthApp other) {
        return other != null && eq(authorizeUrl, other.authorizeUrl) && eq(tokenUrl, other.tokenUrl)
                && eq(clientId, other.clientId);
    }

    static KnowledgeOAuthApp of(String config) {
        JsonNode node = tree(config).path(KEY);
        if (!node.isObject()) {
            return null;
        }
        return new KnowledgeOAuthApp(text(node, "authorizeUrl"), text(node, "tokenUrl"), text(node, "clientId"),
                text(node, "clientSecretCipher"), text(node, "scopes"));
    }

    /** {@code config} with this app in place of whatever was there (null removes it). */
    static String into(String config, KnowledgeOAuthApp app) {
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
