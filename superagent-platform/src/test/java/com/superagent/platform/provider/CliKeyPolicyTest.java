package com.superagent.platform.provider;

import com.superagent.core.chat.RunCredential;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.platform.settings.SettingsService;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A CLI the gateway doesn't proxy never gets the company Key unless the company explicitly allows it. */
class CliKeyPolicyTest {

    private static final class Store implements SystemSettingStore {
        private final Map<String, String> values = new HashMap<>();

        @Override
        public Map<String, String> all() {
            return values;
        }

        @Override
        public void put(String key, String value) {
            if (value == null) {
                values.remove(key);
            } else {
                values.put(key, value);
            }
        }
    }

    private static RunCredential key(String apiKey) {
        return new RunCredential("k1", "https://api.google.com", apiKey, false);
    }

    @Test
    void aCliTheGatewayDoesNotProxyIsRefusedTheCompanyKeyByDefault() {
        Store store = new Store();
        CliKeyPolicy policy = new CliKeyPolicy(store);
        assertThatThrownBy(() -> policy.check("codebuddy", key("sk-company")))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("codebuddy")
                .hasMessageContaining("模型网关");
        // The gateway-proxied CLIs get a run token (Gemini's native protocol is proxied too), and runs with no
        // company key (own computer) are untouched.
        assertThatCode(() -> policy.check("claude", key("run-token"))).doesNotThrowAnyException();
        assertThatCode(() -> policy.check("gemini", key("run-token"))).doesNotThrowAnyException();
        assertThatCode(() -> policy.check("gemini", null)).doesNotThrowAnyException();
        assertThatCode(() -> policy.check("gemini", new RunCredential("e", null, "", false))).doesNotThrowAnyException();
    }

    @Test
    void anExplicitlyConfiguredCodeBuddyPoolKeyIsAllowed() {
        Store store = new Store();
        CliKeyPolicy policy = new CliKeyPolicy(store);
        RunCredential pooled = new RunCredential("pool:cb-1", null, "sk-codebuddy", false);
        assertThatCode(() -> policy.check("codebuddy", pooled)).doesNotThrowAnyException();
        // A non-pooled key for CodeBuddy is still refused.
        assertThatThrownBy(() -> policy.check("codebuddy", key("sk-company")))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void theCompanyCanAllowIt() {
        Store store = new Store();
        store.put(SettingsService.ALLOW_CLI_COMPANY_KEY, "true");
        assertThatCode(() -> new CliKeyPolicy(store).check("gemini", key("sk-company")))
                .doesNotThrowAnyException();
    }
}
