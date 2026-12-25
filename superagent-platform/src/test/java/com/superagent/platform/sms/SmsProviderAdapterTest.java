package com.superagent.platform.sms;

import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsException;
import com.superagent.core.sms.SmsException.Reason;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SmsProviderAdapterTest {

    // ---- Tencent ----

    private static final SmsConfig TENCENT_CFG = new SmsConfig("tencent", "签名", "12345",
            Map.of("secretId", "AKID-TEST", "secretKey", "KEY-TEST", "sdkAppId", "1400000001"), Map.of());

    private static TencentSmsSender tencent(TencentSmsSender.Transport t) {
        return new TencentSmsSender(TENCENT_CFG, TencentSmsSender.ENDPOINT, t);
    }

    @Test
    void tencentBuildsSignedRequestAndParsesSuccess() {
        AtomicReference<Map<String, String>> captured = new AtomicReference<>();
        TencentSmsSender sender = tencent((uri, headers, body) -> {
            captured.set(headers);
            return """
                    {"Response":{"SendStatusSet":[{"SerialNo":"sn-1","PhoneNumber":"+8613800138001","Code":"Ok","Message":""}]}}
                    """;
        });
        var result = sender.send("+8613800138001", "12345", Map.of("code", "123456"));
        assertThat(result.messageId()).isEqualTo("sn-1");
        assertThat(captured.get()).containsKey("Authorization");
        assertThat(captured.get().get("Authorization")).startsWith("TC3-HMAC-SHA256");
        assertThat(captured.get()).containsEntry("X-TC-Action", "SendSms");
    }

    @Test
    void tencentMapsApiLevelErrors() {
        Map<String, Reason> cases = Map.of(
                "AuthFailure.SecretIdNotFound", Reason.CREDENTIAL,
                "FailedOperation.SignatureIncorrectOrUnapproved", Reason.SIGN_NOT_APPROVED,
                "FailedOperation.TemplateIncorrectOrUnapproved", Reason.TEMPLATE_NOT_APPROVED,
                "LimitExceeded.PhoneNumberDailyLimit", Reason.RATE_LIMITED,
                "FailedOperation.InsufficientBalanceInSmsPackage", Reason.INSUFFICIENT_BALANCE);
        cases.forEach((code, expected) -> assertThatThrownBy(() ->
                tencent((uri, headers, body) ->
                        "{\"Response\":{\"Error\":{\"Code\":\"" + code + "\",\"Message\":\"m\"}}}").send(
                        "+8613800138001", "12345", Map.of()))
                .isInstanceOfSatisfying(SmsException.class, e -> assertThat(e.reason()).isEqualTo(expected)));
    }

    @Test
    void tencentNetworkErrorHidesCredentials() {
        assertThatThrownBy(() ->
                tencent((uri, h, b) -> { throw new IOException("connect failed " + uri + " key=" + TENCENT_CFG.credentials().get("secretKey")); })
                        .send("+8613800138001", "12345", Map.of()))
                .isInstanceOfSatisfying(SmsException.class, e -> {
                    assertThat(e.reason()).isEqualTo(Reason.NETWORK);
                    assertThat(e.getMessage()).doesNotContain("KEY-TEST");
                    assertThat(e.getCause()).isNull();
                });
    }

    @Test
    void tencentPassesParamValuesInOrder() {
        AtomicReference<String> body = new AtomicReference<>();
        TencentSmsSender sender = tencent((uri, headers, b) -> {
            body.set(b);
            return "{\"Response\":{\"SendStatusSet\":[{\"SerialNo\":\"1\",\"Code\":\"Ok\"}]}}";
        });
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("code", "123456");
        vars.put("minutes", "5");
        sender.send("+8613800138001", "12345", vars);
        assertThat(body.get()).contains("\"TemplateParamSet\":[\"123456\",\"5\"]");
    }

    // ---- Huawei ----

    private static final SmsConfig HUAWEI_CFG = new SmsConfig("huawei", "签名", "TPL_1",
            Map.of("appKey", "HWKEY", "appSecret", "HWSECRET", "sender", "86123456"), Map.of());

    private static HuaweiSmsSender huawei(HuaweiSmsSender.Transport t) {
        return new HuaweiSmsSender(HUAWEI_CFG, HuaweiSmsSender.DEFAULT_ENDPOINT, t);
    }

    @Test
    void huaweiBuildWsseHeaderAndFormBody() {
        AtomicReference<String> sentBody = new AtomicReference<>();
        AtomicReference<Map<String, String>> sentHeaders = new AtomicReference<>();
        HuaweiSmsSender sender = huawei((uri, headers, body) -> {
            sentBody.set(body);
            sentHeaders.set(headers);
            return "{\"code\":\"000000\",\"result\":[{\"smsMsgId\":\"hw-1\"}]}";
        });
        var result = sender.send("+8613800138001", "TPL_1", Map.of("code", "987654"));
        assertThat(result.messageId()).isEqualTo("hw-1");
        assertThat(sentHeaders.get().get("X-WSSE")).startsWith("UsernameToken Username=\"HWKEY\"");
        assertThat(sentBody.get()).contains("from=").contains("templateId=TPL_1");
    }

    @Test
    void huaweiMapsErrorCodes() {
        Map<String, Reason> cases = Map.of(
                "000001", Reason.CREDENTIAL,
                "000039", Reason.SIGN_NOT_APPROVED,
                "000041", Reason.TEMPLATE_NOT_APPROVED,
                "000003", Reason.PHONE_FORMAT,
                "000018", Reason.RATE_LIMITED);
        cases.forEach((code, expected) -> assertThatThrownBy(() ->
                huawei((uri, h, b) -> "{\"code\":\"" + code + "\",\"description\":\"err\"}").send(
                        "+8613800138001", "TPL_1", Map.of()))
                .isInstanceOfSatisfying(SmsException.class, e -> assertThat(e.reason()).isEqualTo(expected)));
    }

    @Test
    void huaweiNetworkErrorHidesCredentials() {
        assertThatThrownBy(() ->
                huawei((uri, h, b) -> { throw new IOException("fail " + HUAWEI_CFG.credentials().get("appSecret")); })
                        .send("+8613800138001", "TPL_1", Map.of()))
                .isInstanceOfSatisfying(SmsException.class, e -> {
                    assertThat(e.reason()).isEqualTo(Reason.NETWORK);
                    assertThat(e.getMessage()).doesNotContain("HWSECRET");
                });
    }

    @Test
    void huaweiEndpointValidationBlocksNonOfficialUrls() {
        assertThatThrownBy(() -> HuaweiSmsProvider.validateHuaweiEndpoint("http://169.254.169.254/latest/meta-data"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("HTTPS");
        assertThatThrownBy(() -> HuaweiSmsProvider.validateHuaweiEndpoint("https://evil.example.com/sms"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("myhuaweicloud.com");
        // valid official endpoint should not throw
        HuaweiSmsProvider.validateHuaweiEndpoint("https://smsapi.cn-north-4.myhuaweicloud.com");
    }
}
