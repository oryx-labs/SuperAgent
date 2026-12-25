package com.superagent.core.sms;

import java.util.Map;

/**
 * Per-company SMS configuration. The {@code credentials} map holds provider-specific keys (e.g. accessKeyId,
 * secretKey); it is never included in {@link #toString()} to avoid accidental logging.
 *
 * <p>JSON (de)serialization lives in the platform module where Jackson is available.
 */
public record SmsConfig(
        String provider,
        String signName,
        String loginTemplateCode,
        Map<String, String> credentials,
        Map<String, String> options) {

    /** Convenience accessors kept for Aliyun backward compat. */
    public String accessKeyId() { return credentials.getOrDefault("accessKeyId", ""); }
    public String accessKeySecret() { return credentials.getOrDefault("accessKeySecret", ""); }

    @Override
    public String toString() {
        return "SmsConfig[provider=" + provider + ", signName=" + signName +
                ", loginTemplateCode=" + loginTemplateCode + ", credentials=hidden]";
    }
}
