package com.superagent.event.web;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** QQ's Ed25519 proof: pushes are signed over timestamp + body with the key pair seeded by BotSecret. */
class QqBotConnectorTest {

    /** 32 bytes, as QQ's BotSecret is. */
    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    void aPushIsVerifiedWithTheBotsEd25519Key() {
        String timestamp = "1700000000";
        String body = "{\"t\":\"C2C_MESSAGE_CREATE\"}";
        String signature = QqBotConnector.sign(SECRET, timestamp + body);

        assertThat(QqBotConnector.signatureOk(SECRET, headers(timestamp, signature), body)).isTrue();
        assertThat(QqBotConnector.signatureOk(SECRET, headers(timestamp, signature), body + "x")).isFalse();
        assertThat(QqBotConnector.signatureOk(SECRET, headers(timestamp, "00"), body)).isFalse();
    }

    @Test
    void theChallengeSignatureCoversEventTsAndThePlainToken() {
        String timestamp = "1700000000";
        String plainToken = "token";
        String signature = QqBotConnector.sign(SECRET, timestamp + plainToken);

        assertThat(QqBotConnector.signatureOk(SECRET, headers(timestamp, signature), plainToken)).isTrue();
    }

    @Test
    void aChallengeShapedLikeJsonIsRefused() {
        assertThat(QqBotConnector.challengeOk("1700000000", "plain-token")).isTrue();
        assertThat(QqBotConnector.challengeOk("1700000000", "{\"a\":1}")).isFalse();
        assertThat(QqBotConnector.challengeOk("not-a-time", "token")).isFalse();
    }

    @Test
    void aSecretThatIsNot32BytesIsRefused() {
        assertThatThrownBy(() -> QqBotConnector.sign("short", "x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Map<String, String> headers(String timestamp, String signature) {
        return Map.of("X-Signature-Timestamp", timestamp, "X-Signature-Ed25519", signature);
    }
}
