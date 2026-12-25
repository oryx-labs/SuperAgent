package com.superagent.platform.sms;

import com.superagent.api.settings.SmsFieldDto;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsSender;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class TwilioSmsProvider implements SmsProvider {

    private static final List<SmsFieldDto> FIELDS = List.of(
            new SmsFieldDto("accountSid", "Account SID", "ACxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx", false, true),
            new SmsFieldDto("authToken", "Auth Token", "留空保持不变", true, true),
            new SmsFieldDto("fromNumber", "发送号码", "+1xxxxxxxxxx 或 Messaging Service SID", false, true));

    @Override
    public String id() { return "twilio"; }

    @Override
    public String label() { return "Twilio"; }

    @Override
    public List<SmsFieldDto> fields() { return FIELDS; }

    @Override
    public SmsSender create(SmsConfig config) {
        return new TwilioSmsSender(config);
    }
}
