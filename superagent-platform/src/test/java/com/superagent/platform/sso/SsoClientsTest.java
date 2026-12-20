package com.superagent.platform.sso;

import com.superagent.api.integration.SaveIntegrationRequest;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.platform.integration.ChannelModeService;
import com.superagent.platform.integration.IntegrationService;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Feishu, Lark and DingTalk sign-in: where the browser is sent, and that a half-configured app offers nothing. */
class SsoClientsTest {

    private final Map<String, String> settings = new HashMap<>();

    @Test
    void feishuUsesItsAccountsEndpointAndCanonicalRedirect() {
        IntegrationService integrations = integrations();
        integrations.update("feishu", new SaveIntegrationRequest(true,
                Map.of("appId", "app-1", "appSecret", "secret")), "admin");
        FeishuSsoClient client = new FeishuSsoClient(integrations);

        assertThat(client.ready()).isTrue();
        assertThat(client.authorizeUrl("https://ai.acme.com/api/v1/auth/sso/feishu/callback", "st"))
                .startsWith("https://accounts.feishu.cn/open-apis/authen/v1/authorize?")
                .contains("client_id=app-1")
                .contains("redirect_uri=https%3A%2F%2Fai.acme.com%2Fapi%2Fv1%2Fauth%2Fsso%2Ffeishu%2Fcallback")
                .contains("response_type=code")
                .contains("state=st");
    }

    @Test
    void larkUsesItsOwnAccountsHost() {
        IntegrationService integrations = integrations();
        integrations.update("feishu", new SaveIntegrationRequest(true,
                Map.of("domain", "lark", "appId", "app-1", "appSecret", "secret")), "admin");

        assertThat(new FeishuSsoClient(integrations).authorizeUrl("https://ai.acme.com/cb", "st"))
                .startsWith("https://accounts.larksuite.com/");
    }

    @Test
    void dingtalkSendsTheBrowserToItsQrLogin() {
        IntegrationService integrations = integrations();
        integrations.update("dingtalk", new SaveIntegrationRequest(true,
                Map.of("clientId", "id-1", "clientSecret", "secret")), "admin");
        DingTalkSsoClient client = new DingTalkSsoClient(integrations);

        assertThat(client.ready()).isTrue();
        assertThat(client.authorizeUrl("https://ai.acme.com/cb", "st"))
                .startsWith("https://login.dingtalk.com/oauth2/auth?")
                .contains("client_id=id-1")
                .contains("redirect_uri=https%3A%2F%2Fai.acme.com%2Fcb")
                .contains("state=st");
    }

    @Test
    void oidcAsksForPkceOnlyWhenGivenAChallenge() {
        String plain = OidcSsoClient.authorizeEndpoint("https://idp.example/authorize", "id-1",
                "https://ai.acme.com/cb", "openid email", "st", null);
        assertThat(plain).contains("response_type=code").contains("state=st")
                .doesNotContain("code_challenge");

        String pkce = OidcSsoClient.authorizeEndpoint("https://idp.example/authorize", "id-1",
                "https://ai.acme.com/cb", "openid email", "st", "abc_DEF-1");
        assertThat(pkce).contains("code_challenge=abc_DEF-1").contains("code_challenge_method=S256");
    }

    @Test
    void nothingIsOfferedUntilTheAppIsConfigured() {
        IntegrationService integrations = integrations();
        assertThat(new FeishuSsoClient(integrations).ready()).isFalse();
        assertThat(new DingTalkSsoClient(integrations).ready()).isFalse();
    }

    private IntegrationService integrations() {
        FakeSettings store = new FakeSettings(settings);
        SecretCipher cipher = new SecretCipher(Base64.getEncoder().encodeToString(new byte[32]), "/tmp/unused");
        return new IntegrationService(store, cipher, event -> { },
                new ChannelModeService(store, event -> { }));
    }

    private record FakeSettings(Map<String, String> values) implements SystemSettingStore {
        // Fields left blank are stored as null, so a copy must tolerate them.
        @Override public Map<String, String> all() { return new HashMap<>(values); }
        @Override public void put(String key, String value) { values.put(key, value); }
    }

    @Test
    void oidcReadsGroupsAndRolesOnlyWhenTheProviderSendsThem() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
        org.assertj.core.api.Assertions.assertThat(OidcSsoClient.groups(json.readTree("{\"sub\":\"s\"}"))).isNull();
        org.assertj.core.api.Assertions.assertThat(OidcSsoClient.groups(json.readTree(
                "{\"groups\":[\"sales\",\" \",\"eng\"],\"roles\":\"admin, auditor sales\"}")))
                .containsExactly("sales", "eng", "admin", "auditor");
        org.assertj.core.api.Assertions.assertThat(OidcSsoClient.groups(json.readTree("{\"groups\":[]}"))).isEmpty();
    }
}
