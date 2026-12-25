package com.superagent.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import com.superagent.core.sms.SmsSender;
import com.superagent.core.user.UserStore;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Text messages through the company's SMS account (already configured for sign-in codes). The configuration names
 * the provider template; the recipient is the user the notification is for, whose phone must be on file.
 *
 * <p>Optional config key {@code paramOrder}: comma-separated variable names that reorder the variables map for
 * positional-param providers (Tencent, Huawei). Example: {@code "title,body"}.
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
        Map<String, String> base = new LinkedHashMap<>();
        base.put("title", NotifyTemplate.headline(n));
        base.put("severity", n.severity().name().toLowerCase());
        base.put("body", NotifyTemplate.sms(n, 70));
        Map<String, String> variables = applyParamOrder(base, cfg.get("paramOrder"));
        sms.send(phone, template, variables);
    }

    /**
     * If paramOrder is set, return a LinkedHashMap with keys in the requested order (unknown keys are appended).
     * Otherwise return the original map unchanged (iteration order doesn't matter for named-param providers).
     */
    static Map<String, String> applyParamOrder(Map<String, String> base, String paramOrder) {
        if (paramOrder == null || paramOrder.isBlank()) return base;
        List<String> order = Arrays.stream(paramOrder.split(","))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .toList();
        Map<String, String> result = new LinkedHashMap<>();
        for (String key : order) {
            if (base.containsKey(key)) result.put(key, base.get(key));
        }
        // append any remaining keys not mentioned in paramOrder
        base.forEach((k, v) -> result.putIfAbsent(k, v));
        return result;
    }
}
