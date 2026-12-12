package com.superagent.event.web;

import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The safe-mode envelope and the SHA-1 proof WeChat official accounts send. */
class WeChatMpConnectorTest {

    @Test
    void aSafeModeCallbackIsDecryptedBackToItsXml() throws Exception {
        String aesKey = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
        String xml = "<xml><MsgType><![CDATA[text]]></MsgType><Content>hi</Content></xml>";

        assertThat(WeChatMpMessage.decrypt(aesKey, encrypt(aesKey, xml))).isEqualTo(xml);
    }

    @Test
    void aMalformedEnvelopeIsRefused() {
        assertThatThrownBy(() -> WeChatMpMessage.decrypt(
                Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]), "not-base64"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theSignatureCoversTheEncryptedPayloadToo() {
        String plain = WeChatMpConnector.signature("t", "1", "n");
        String safe = WeChatMpConnector.signature("t", "1", "n", "<xml>");

        assertThat(safe).isEqualTo(WeChatMpConnector.signature("t", "1", "n", "<xml>"));
        assertThat(safe).isNotEqualTo(plain);
        assertThat(safe).isNotEqualTo(WeChatMpConnector.signature("t", "1", "n", "<other>"));
    }

    private static String encrypt(String aesKey, String xml) throws Exception {
        byte[] key = Base64.getUrlDecoder().decode(aesKey + "=");
        byte[] bytes = xml.getBytes(StandardCharsets.UTF_8);
        byte[] appId = "wxapp".getBytes(StandardCharsets.UTF_8);
        ByteBuffer payload = ByteBuffer.allocate(16 + 4 + bytes.length + appId.length);
        payload.put(new byte[16]);
        payload.putInt(bytes.length);
        payload.put(bytes);
        payload.put(appId);

        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new IvParameterSpec(Arrays.copyOfRange(key, 0, 16)));
        return Base64.getEncoder().encodeToString(cipher.doFinal(payload.array()));
    }
}
