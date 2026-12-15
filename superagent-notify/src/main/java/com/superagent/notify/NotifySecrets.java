package com.superagent.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.security.SecretCipher;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Encrypts a channel's configuration before it is stored and reads it back only when sending. */

@Component
public class NotifySecrets {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final SecretCipher cipher;

    public NotifySecrets(SecretCipher cipher) {
        this.cipher = cipher;
    }

    public String encrypt(Map<String, String> config) {
        try {
            return cipher.encrypt(JSON.writeValueAsString(config == null ? Map.of() : config));
        } catch (Exception e) {
            throw new IllegalStateException("cannot encode the channel configuration", e);
        }
    }

    /** The configuration as the JSON the channel's adapter parses; "{}" when this instance has none. */
    public String decrypt(String stored) {
        return stored == null || stored.isBlank() ? "{}" : cipher.decrypt(stored);
    }
}
