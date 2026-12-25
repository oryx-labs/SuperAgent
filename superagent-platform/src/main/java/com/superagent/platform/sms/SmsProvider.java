package com.superagent.platform.sms;

import com.superagent.api.settings.SmsFieldDto;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsSender;

import java.util.List;

/** An SMS provider adapter: creates a configured sender from a company's SmsConfig. */
public interface SmsProvider {

    /** Provider ID as stored in SmsConfig.provider(), e.g. "aliyun", "tencent", "huawei", "twilio". */
    String id();

    /** Human-readable label for display in the UI. */
    String label();

    /** The credential fields this provider needs (shown as form fields in the settings UI). */
    List<SmsFieldDto> fields();

    /** Create a sender configured with the given per-company config. */
    SmsSender create(SmsConfig config);
}
