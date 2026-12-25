package com.superagent.platform.sms;

import com.superagent.api.settings.SmsFieldDto;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsSender;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;

@Component
public class HuaweiSmsProvider implements SmsProvider {

    private static final List<SmsFieldDto> FIELDS = List.of(
            new SmsFieldDto("appKey", "APP Key", "APP Key", false, true),
            new SmsFieldDto("appSecret", "APP Secret", "留空保持不变", true, true),
            new SmsFieldDto("sender", "短信号码/通道号", "发送短信的号码", false, true),
            new SmsFieldDto("url", "API 端点", "留空使用默认端点（https://*.myhuaweicloud.com）", false, false));

    @Override
    public String id() { return "huawei"; }

    @Override
    public String label() { return "华为云短信"; }

    @Override
    public List<SmsFieldDto> fields() { return FIELDS; }

    @Override
    public SmsSender create(SmsConfig config) {
        String url = config.credentials().getOrDefault("url", "");
        if (url.isBlank()) {
            return new HuaweiSmsSender(config);
        }
        validateHuaweiEndpoint(url);
        return new HuaweiSmsSender(config, url);
    }

    // Prevents SSRF: only official Huawei Cloud SMS endpoints are accepted.
    static void validateHuaweiEndpoint(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("华为云短信端点不合法：" + url);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("华为云短信端点必须使用 HTTPS");
        }
        String host = uri.getHost();
        if (host == null || !host.endsWith(".myhuaweicloud.com")) {
            throw new IllegalArgumentException("华为云短信端点必须以 .myhuaweicloud.com 结尾");
        }
    }
}
