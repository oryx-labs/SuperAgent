package com.superagent.platform.sms;

import com.superagent.api.settings.SmsFieldDto;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsSender;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class TencentSmsProvider implements SmsProvider {

    private static final List<SmsFieldDto> FIELDS = List.of(
            new SmsFieldDto("secretId", "Secret ID", "Secret ID", false, true),
            new SmsFieldDto("secretKey", "Secret Key", "留空保持不变", true, true),
            new SmsFieldDto("sdkAppId", "SDK App ID", "SMS SDK AppID（以 1400 开头）", false, true),
            new SmsFieldDto("region", "地域", "留空默认 ap-guangzhou", false, false));

    @Override
    public String id() { return "tencent"; }

    @Override
    public String label() { return "腾讯云短信"; }

    @Override
    public List<SmsFieldDto> fields() { return FIELDS; }

    @Override
    public SmsSender create(SmsConfig config) {
        return new TencentSmsSender(config);
    }
}
