package com.superagent.platform.sms;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.connector.ConnectorCredential;
import com.superagent.core.connector.ConnectorCredentialStore;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsException;
import com.superagent.core.sms.SmsException.Reason;
import com.superagent.core.sms.SmsResult;
import com.superagent.core.sms.SmsSender;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** The current company's SMS sender: its account is kept encrypted, per company, next to the connector secrets. */
@Service
public class SmsService implements SmsSender {

    static final String CONNECTOR_ID = "sms";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ConnectorCredentialStore credentials;
    private final SecretCipher cipher;
    private final SmsProviders providers;

    @org.springframework.beans.factory.annotation.Autowired
    public SmsService(ConnectorCredentialStore credentials, SecretCipher cipher, SmsProviders providers) {
        this.credentials = credentials;
        this.cipher = cipher;
        this.providers = providers;
    }

    /** For tests: wraps a single factory function as the aliyun provider. */
    SmsService(ConnectorCredentialStore credentials, SecretCipher cipher, Function<SmsConfig, SmsSender> factory) {
        this(credentials, cipher, SmsProviders.forTest(factory));
    }

    public void save(SmsConfig config) {
        try {
            credentials.save(new ConnectorCredential(CONNECTOR_ID, ConnectorCredential.COMPANY,
                    cipher.encrypt(JSON.writeValueAsString(config)), config.signName(), Instant.now()));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public Optional<SmsConfig> config() {
        return credentials.find(CONNECTOR_ID, ConnectorCredential.COMPANY).map(c -> {
            try {
                return parseSmsConfig(cipher.decrypt(c.secretCipher()));
            } catch (IOException e) {
                throw new IllegalStateException("The stored SMS configuration cannot be read");
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static SmsConfig parseSmsConfig(String json) throws IOException {
        Map<String, Object> raw = JSON.readValue(json, Map.class);
        String provider = (String) raw.get("provider");
        String signName = (String) raw.get("signName");
        String loginTemplateCode = (String) raw.get("loginTemplateCode");
        if (provider == null || provider.isBlank()) {
            // Legacy aliyun: {"accessKeyId":"...","accessKeySecret":"...","signName":"...","loginTemplateCode":"..."}
            Map<String, String> creds = new LinkedHashMap<>();
            String akId = (String) raw.get("accessKeyId");
            String akSecret = (String) raw.get("accessKeySecret");
            if (akId != null) creds.put("accessKeyId", akId);
            if (akSecret != null) creds.put("accessKeySecret", akSecret);
            return new SmsConfig("aliyun", signName, loginTemplateCode, Map.copyOf(creds), Map.of());
        }
        Map<String, String> creds = raw.get("credentials") instanceof Map<?, ?> m
                ? (Map<String, String>) m : Map.of();
        Map<String, String> opts = raw.get("options") instanceof Map<?, ?> m
                ? (Map<String, String>) m : Map.of();
        return new SmsConfig(provider, signName, loginTemplateCode, Map.copyOf(creds), Map.copyOf(opts));
    }

    @Override
    public SmsResult send(String phone, String template, Map<String, String> variables) {
        SmsConfig config = config().orElseThrow(() -> new SmsException(Reason.NOT_CONFIGURED, null));
        String code = LOGIN_CODE.equals(template) ? config.loginTemplateCode() : template;
        return providers.create(config).send(phone, code, variables);
    }
}
