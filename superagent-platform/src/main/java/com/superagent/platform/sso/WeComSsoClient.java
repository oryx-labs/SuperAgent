package com.superagent.platform.sso;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.platform.integration.IntegrationService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;

/**
 * 企业微信网页授权: the browser is sent to WeCom, which returns a code; the code is exchanged for the person's WeCom
 * user id. That id is what the platform binds to an employee (and what a directory sync already knows), so the same
 * account is reached whether they signed in here or the organisation was synced.
 */
@Component
class WeComSsoClient implements SsoClient {

    private static final String AUTHORIZE = "https://open.weixin.qq.com/connect/oauth2/authorize";
    private static final String BASE = "https://qyapi.weixin.qq.com/cgi-bin";

    private final IntegrationService integrations;

    WeComSsoClient(IntegrationService integrations) {
        this.integrations = integrations;
    }

    @Override
    public String provider() {
        return "wecom";
    }

    @Override
    public String label() {
        return "企业微信";
    }

    @Override
    public boolean ready() {
        return integrations.ready(IntegrationService.WECOM);
    }

    @Override
    public String authorizeUrl(String redirectUri, String state) {
        String corp = integrations.value(IntegrationService.WECOM, "corpId")
                .orElseThrow(() -> new IllegalStateException("企业微信未配置 CorpId"));
        String agent = integrations.value(IntegrationService.WECOM, "agentId").orElse("");
        return AUTHORIZE + "?appid=" + SsoHttp.enc(corp)
                + "&redirect_uri=" + SsoHttp.enc(redirectUri)
                + "&response_type=code&scope=snsapi_base&state=" + SsoHttp.enc(state)
                + (agent.isEmpty() ? "" : "&agentid=" + SsoHttp.enc(agent))
                + "#wechat_redirect";
    }

    @Override
    public SsoIdentity exchange(String code, String redirectUri) throws IOException, InterruptedException {
        String corp = integrations.value(IntegrationService.WECOM, "corpId").orElseThrow();
        String secret = integrations.value(IntegrationService.WECOM, "secret").orElseThrow();
        JsonNode token = SsoHttp.get(BASE + "/gettoken?corpid=" + SsoHttp.enc(corp)
                + "&corpsecret=" + SsoHttp.enc(secret), Map.of());
        String accessToken = token.path("access_token").asText(null);
        if (accessToken == null) {
            throw new IOException("企业微信 gettoken 失败：" + token.path("errmsg").asText(""));
        }
        JsonNode me = SsoHttp.get(BASE + "/auth/getuserinfo?access_token=" + SsoHttp.enc(accessToken)
                + "&code=" + SsoHttp.enc(code), Map.of());
        String userId = me.path("UserId").asText(null);
        if (userId == null || userId.isBlank()) {
            throw new IOException("企业微信没有返回成员身份（可能不是本企业成员）");
        }
        return new SsoIdentity(provider(), userId, null);
    }
}
