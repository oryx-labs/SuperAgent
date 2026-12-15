package com.superagent.notify;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;

/** HMAC-SHA256 as the group robots and webhooks expect it. */
final class Hmac {

    private Hmac() {
    }

    static String base64(String key, String data) {
        return Base64.getEncoder().encodeToString(bytes(key, data));
    }

    static String hex(String key, String data) {
        return HexFormat.of().formatHex(bytes(key, data));
    }

    private static byte[] bytes(String key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(data == null ? new byte[0] : data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 is unavailable", e);
        }
    }
}
