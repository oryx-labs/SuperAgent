package com.superagent.platform.sms;

import com.superagent.api.settings.SmsFieldDto;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsSender;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AliyunSmsProvider implements SmsProvider {

    private static final List<SmsFieldDto> FIELDS = List.of(
            new SmsFieldDto("accessKeyId", "AccessKey ID", "AccessKey ID", false, true),
            new SmsFieldDto("accessKeySecret", "AccessKey Secret", "留空保持不变", true, true));

    @Override
    public String id() { return "aliyun"; }

    @Override
    public String label() { return "阿里云短信"; }

    @Override
    public List<SmsFieldDto> fields() { return FIELDS; }

    @Override
    public SmsSender create(SmsConfig config) {
        return new AliyunSmsSender(config);
    }
}
