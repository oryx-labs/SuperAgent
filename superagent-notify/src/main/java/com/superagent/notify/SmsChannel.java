package com.superagent.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import com.superagent.core.sms.SmsSender;
import com.superagent.core.user.UserStore;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Text messages through the company's SMS account (already configured for sign-in codes). The configuration names
 * the provider template; the recipient is the user the notification is for, whose phone must be on file.
 */
@Component
public class SmsChannel implements NotifyChannel {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> CONFIG = new TypeReference<>() { };

    private final SmsSender sms;
    private final UserStore users;

    public SmsChannel(SmsSender sms, UserStore users) {
        this.sms = sms;
        this.users = users;
    }

    @Override
    public ChannelType type() {
        return ChannelType.SMS;
    }

    @Override
    public void send(ChannelInstance channel, Notification n, String config, String target) throws Exception {
        Map<String, String> cfg = config == null || config.isBlank() ? Map.of() : JSON.readValue(config, CONFIG);
        String template = cfg.get("template");
        if (template == null || template.isBlank()) {
            throw new IllegalArgumentException("这个短信渠道没有填模板");
        }
        String phone = users.findById(target).map(u -> u.phone()).orElse(null);
        if (phone == null || phone.isBlank()) {
            throw new IllegalArgumentException("收件人没有登记手机号");
        }
        sms.send(phone, template, Map.of("title", NotifyTemplate.headline(n),
                "severity", n.severity().name().toLowerCase(),
                "body", NotifyTemplate.sms(n, 70)));
    }
}
