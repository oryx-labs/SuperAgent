package com.superagent.platform.sso;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.platform.integration.IntegrationService;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

/**
 * 钉钉扫码登录: DingTalk returns a temporary authorization code; exchanging it gives the enterprise {@code userid},
 * which is exactly what the address book sync stores (and what activation binds). A DingTalk account that is not a
 * member of the company has no userid and is refused.
 */
@Component
class DingTalkSsoClient implements SsoClient {

    private static final String AUTHORIZE = "https://login.dingtalk.com/oauth2/auth";
    private static final String USER_INFO_BY_CODE = "https://oapi.dingtalk.com/sns/getuserinfo_bycode";

    private final IntegrationService integrations;

    DingTalkSsoClient(IntegrationService integrations) {
        this.integrations = integrations;
    }

    @Override
    public String provider() {
        return "dingtalk";
    }

    @Override
    public String label() {
        return "钉钉";
    }

    @Override
    public boolean ready() {
        return integrations.ready(IntegrationService.DINGTALK);
    }

    @Override
    public String authorizeUrl(String redirectUri, String state) {
        String clientId = integrations.value(IntegrationService.DINGTALK, "clientId")
                .orElseThrow(() -> new IllegalStateException("钉钉未配置 Client ID"));
        return AUTHORIZE + "?redirect_uri=" + SsoHttp.enc(redirectUri)
                + "&response_type=code&client_id=" + SsoHttp.enc(clientId)
                + "&scope=openid&state=" + SsoHttp.enc(state) + "&prompt=consent";
    }

    @Override
    public SsoIdentity exchange(String code, String redirectUri) throws IOException, InterruptedException {
        String clientId = integrations.value(IntegrationService.DINGTALK, "clientId").orElseThrow();
        String secret = integrations.value(IntegrationService.DINGTALK, "clientSecret").orElseThrow();
        String timestamp = String.valueOf(System.currentTimeMillis());
        JsonNode answer = SsoHttp.postJson(USER_INFO_BY_CODE + "?accessKey=" + SsoHttp.enc(clientId)
                        + "&timestamp=" + timestamp + "&signature=" + SsoHttp.enc(signature(timestamp, secret)),
                "{\"tmp_auth_code\":\"" + code.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}",
                Map.of());
        if (answer.path("errcode").asInt(0) != 0) {
            throw new IOException("钉钉登录失败：" + answer.path("errmsg").asText(""));
        }
        JsonNode info = answer.path("user_info");
        String userId = info.path("userid").asText(null);
        if (userId == null || userId.isBlank()) {
            throw new IOException("这个钉钉账号不是本企业成员");
        }
        String nick = info.path("nick").asText(null);
        return new SsoIdentity(provider(), userId, nick == null || nick.isBlank() ? null : nick);
    }

    /** DingTalk's signature: HmacSHA256 of the timestamp with the app secret, base64, then URL-encoded by the caller. */
    private static String signature(String timestamp, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(timestamp.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 is always available", e);
        }
    }
}
