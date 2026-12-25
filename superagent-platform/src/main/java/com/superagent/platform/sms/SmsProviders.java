package com.superagent.platform.sms;

import com.superagent.api.settings.SmsFieldDto;
import com.superagent.api.settings.SmsProviderOptionDto;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsException;
import com.superagent.core.sms.SmsException.Reason;
import com.superagent.core.sms.SmsSender;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Registry of all available SMS providers; dispatches SmsConfig to the right one. */
@Component
public class SmsProviders {

    private final Map<String, SmsProvider> providers;

    public SmsProviders(List<SmsProvider> providers) {
        Map<String, SmsProvider> map = new LinkedHashMap<>();
        providers.forEach(p -> map.put(p.id(), p));
        this.providers = Map.copyOf(map);
    }

    /** For tests: wraps a function that ignores the config. The provider ID "aliyun" is used as default. */
    static SmsProviders forTest(Function<SmsConfig, SmsSender> factory) {
        return new SmsProviders(List.of(new SmsProvider() {
            public String id() { return "aliyun"; }
            public String label() { return "Alibaba Cloud SMS"; }
            public List<SmsFieldDto> fields() { return List.of(); }
            public SmsSender create(SmsConfig config) { return factory.apply(config); }
        }));
    }

    public SmsSender create(SmsConfig config) {
        SmsProvider p = providers.get(config.provider());
        if (p == null) throw new SmsException(Reason.NOT_CONFIGURED, "不支持的短信服务商：" + config.provider());
        return p.create(config);
    }

    public Set<String> providerIds() {
        return providers.keySet();
    }

    public List<SmsFieldDto> fieldsFor(String providerId) {
        SmsProvider p = providers.get(providerId);
        return p == null ? List.of() : p.fields();
    }

    public List<SmsProviderOptionDto> providerOptions() {
        return providers.values().stream()
                .map(p -> new SmsProviderOptionDto(p.id(), p.label(), p.fields()))
                .toList();
    }
}
