package com.superagent.platform.sso;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.platform.integration.IntegrationService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;

/**
 * 飞书 / Lark 网页登录（OAuth 2.0）：the browser goes to Feishu, which returns a code; the code is exchanged for a user
 * access token, and the caller's open_id is what an employee is bound to. The same app that syncs the contact list
 * (and therefore already bound the open_id when activating people) is the login app.
 */
@Component
class FeishuSsoClient implements SsoClient {

    private final IntegrationService integrations;

    FeishuSsoClient(IntegrationService integrations) {
        this.integrations = integrations;
    }

    @Override
    public String provider() {
        return "feishu";
    }

    @Override
    public String label() {
        return "飞书 / Lark";
    }

    @Override
    public boolean ready() {
        return integrations.ready(IntegrationService.FEISHU);
    }

    @Override
    public String authorizeUrl(String redirectUri, String state) {
        String appId = integrations.value(IntegrationService.FEISHU, "appId")
                .orElseThrow(() -> new IllegalStateException("飞书未配置 App ID"));
        return accountsBase() + "/open-apis/authen/v1/authorize?client_id=" + SsoHttp.enc(appId)
                + "&redirect_uri=" + SsoHttp.enc(redirectUri)
                + "&response_type=code&state=" + SsoHttp.enc(state);
    }

    @Override
    public SsoIdentity exchange(String code, String redirectUri) throws IOException, InterruptedException {
        String appId = integrations.value(IntegrationService.FEISHU, "appId").orElseThrow();
        String secret = integrations.value(IntegrationService.FEISHU, "appSecret").orElseThrow();
        JsonNode token = SsoHttp.postJson(openBase() + "/open-apis/authen/v2/oauth/token",
                "{\"grant_type\":\"authorization_code\",\"client_id\":" + quote(appId)
                        + ",\"client_secret\":" + quote(secret)
                        + ",\"code\":" + quote(code)
                        + ",\"redirect_uri\":" + quote(redirectUri) + "}",
                Map.of());
        String accessToken = token.path("access_token").asText(null);
        if (accessToken == null) {
            throw new IOException("飞书没有返回 user_access_token：" + token.path("error_description").asText(""));
        }
        JsonNode me = SsoHttp.get(openBase() + "/open-apis/authen/v1/user_info",
                Map.of("Authorization", "Bearer " + accessToken));
        JsonNode data = me.path("data");
        String openId = data.path("open_id").asText(null);
        if (openId == null || openId.isBlank()) {
            throw new IOException("飞书没有返回 open_id：" + me.path("msg").asText(""));
        }
        String name = data.path("name").asText(null);
        return new SsoIdentity(provider(), openId, name == null || name.isBlank() ? null : name);
    }

    private String openBase() {
        return IntegrationService.FEISHU_DOMAIN_LARK.equals(domain())
                ? "https://open.larksuite.com" : "https://open.feishu.cn";
    }

    private String accountsBase() {
        return IntegrationService.FEISHU_DOMAIN_LARK.equals(domain())
                ? "https://accounts.larksuite.com" : "https://accounts.feishu.cn";
    }

    private String domain() {
        return integrations.value(IntegrationService.FEISHU, "domain").orElse(IntegrationService.FEISHU_DOMAIN_FEISHU);
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
