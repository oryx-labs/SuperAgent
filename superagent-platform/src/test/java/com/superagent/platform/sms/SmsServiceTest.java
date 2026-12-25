package com.superagent.platform.sms;

import com.superagent.core.connector.ConnectorCredential;
import com.superagent.core.connector.ConnectorCredentialStore;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsException;
import com.superagent.core.sms.SmsException.Reason;
import com.superagent.core.sms.SmsResult;
import com.superagent.core.sms.SmsSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SmsServiceTest {

    private static ConnectorCredentialStore inMemoryStore() {
        Map<String, ConnectorCredential> rows = new HashMap<>();
        return new ConnectorCredentialStore() {
            public Optional<ConnectorCredential> find(String c, String o) { return Optional.ofNullable(rows.get(c + o)); }
            public List<ConnectorCredential> list(String c) { return List.of(); }
            public ConnectorCredential save(ConnectorCredential x) { rows.put(x.connectorId() + x.owner(), x); return x; }
            public void delete(String c, String o) { rows.remove(c + o); }
            public void deleteAll(String c) { }
            @Override public void deleteByOwner(String owner) { }
        };
    }

    @Test
    void dispatchesToRegisteredProvider(@TempDir Path dir) {
        String[] used = { null };
        SmsProviders providers = SmsProviders.forTest(cfg -> (phone, tpl, vars) -> {
            used[0] = tpl;
            return new SmsResult("ok");
        });
        SmsService service = new SmsService(inMemoryStore(), new SecretCipher(null, dir.resolve("k").toString()), providers);

        SmsConfig config = new SmsConfig("aliyun", "Sign", "TPL_LOGIN",
                Map.of("accessKeyId", "k1", "accessKeySecret", "s1"), Map.of());
        service.save(config);
        service.send("+8613800138001", SmsSender.LOGIN_CODE, Map.of());
        assertThat(used[0]).isEqualTo("TPL_LOGIN");
    }

    @Test
    void unknownProviderThrowsNotConfigured(@TempDir Path dir) {
        SmsProviders providers = new SmsProviders(List.of(new AliyunSmsProvider()));
        SmsService service = new SmsService(inMemoryStore(), new SecretCipher(null, dir.resolve("k").toString()), providers);
        SmsConfig badProvider = new SmsConfig("unknown_xyz", "Sign", "TPL",
                Map.of("accessKeyId", "k"), Map.of());
        service.save(badProvider);
        assertThatThrownBy(() -> service.send("+8613800138001", SmsSender.LOGIN_CODE, Map.of()))
                .isInstanceOfSatisfying(SmsException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NOT_CONFIGURED));
    }

    @Test
    void notConfiguredWhenNoCredentialSaved(@TempDir Path dir) {
        SmsProviders providers = new SmsProviders(List.of(new AliyunSmsProvider()));
        SmsService service = new SmsService(inMemoryStore(), new SecretCipher(null, dir.resolve("k").toString()), providers);
        assertThatThrownBy(() -> service.send("+8613800138001", SmsSender.LOGIN_CODE, Map.of()))
                .isInstanceOfSatisfying(SmsException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NOT_CONFIGURED));
    }
}
