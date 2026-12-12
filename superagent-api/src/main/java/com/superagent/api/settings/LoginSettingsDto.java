package com.superagent.api.settings;
/**
 * The company's sign-in settings (System Settings → Login Configuration). Null on a save keeps the saved value;
 * secrets ({@code accessKeyId}, {@code accessKeySecret}) are write-only and never returned.
 */
public record LoginSettingsDto(
        Boolean passwordEnabled,
        Boolean phoneEnabled,
        String smsProvider,
        String signName,
        String loginTemplateCode,
        String accessKeyId,
        String accessKeySecret,
        Boolean smsCredentialsSet,
        Integer codeTtlMinutes,
        Integer resendIntervalSeconds,
        Integer dailyLimit,
        Boolean ssoForced,
        Boolean mfaForced) {

    /** Older callers that did not carry the forced-SSO switch. */
    public LoginSettingsDto(Boolean passwordEnabled, Boolean phoneEnabled, String smsProvider, String signName,
                            String loginTemplateCode, String accessKeyId, String accessKeySecret,
                            Boolean smsCredentialsSet, Integer codeTtlMinutes, Integer resendIntervalSeconds,
                            Integer dailyLimit) {
        this(passwordEnabled, phoneEnabled, smsProvider, signName, loginTemplateCode, accessKeyId, accessKeySecret,
                smsCredentialsSet, codeTtlMinutes, resendIntervalSeconds, dailyLimit, null, null);
    }

    public LoginSettingsDto(Boolean passwordEnabled, Boolean phoneEnabled, String smsProvider, String signName,
                            String loginTemplateCode, String accessKeyId, String accessKeySecret,
                            Boolean smsCredentialsSet, Integer codeTtlMinutes, Integer resendIntervalSeconds,
                            Integer dailyLimit, Boolean ssoForced) {
        this(passwordEnabled, phoneEnabled, smsProvider, signName, loginTemplateCode, accessKeyId, accessKeySecret,
                smsCredentialsSet, codeTtlMinutes, resendIntervalSeconds, dailyLimit, ssoForced, null);
    }
}
