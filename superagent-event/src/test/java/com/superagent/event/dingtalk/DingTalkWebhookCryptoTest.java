package com.superagent.event.dingtalk;

import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

/** DingTalk's callback proof: a SHA-1 signature over token/timestamp/nonce/payload, and AES with the robot AesKey. */
class DingTalkWebhookCryptoTest {

    private static final String TOKEN = "callback-token";
    private static final String AES_KEY = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);

    @Test
    void aSignedEncryptedPushDecryptsToItsJson() throws Exception {
        String json = "{\"msgtype\":\"text\",\"text\":{\"content\":\"hi\"}}";
        String encrypted = encrypt(AES_KEY, json);
        String signature = signature(TOKEN, "1", "n", encrypted);

        assertThat(DingTalkConnector.signatureMatches(TOKEN, "1", "n", encrypted, signature)).isTrue();
        assertThat(DingTalkConnector.decrypt(AES_KEY, encrypted)).isEqualTo(json);
        assertThat(DingTalkConnector.signatureMatches(TOKEN, "1", "n", encrypted, "00")).isFalse();
        assertThat(DingTalkConnector.signatureMatches(TOKEN, "1", "n", "other", signature)).isFalse();
    }

    private static String encrypt(String aesKey, String plain) throws Exception {
        byte[] key = Base64.getUrlDecoder().decode(aesKey + "=");
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new IvParameterSpec(Arrays.copyOfRange(key, 0, 16)));
        return Base64.getEncoder().encodeToString(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
    }

    private static String signature(String token, String timestamp, String nonce, String payload) throws Exception {
        String[] parts = {token, timestamp, nonce, payload};
        Arrays.sort(parts);
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1")
                .digest(String.join("", parts).getBytes(StandardCharsets.UTF_8)));
    }
}
