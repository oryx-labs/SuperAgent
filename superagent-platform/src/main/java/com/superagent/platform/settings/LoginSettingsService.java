package com.superagent.platform.settings;

import com.superagent.api.auth.LoginOptionsDto;
import com.superagent.api.settings.LoginSettingsDto;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.verification.LoginPolicy;
import com.superagent.core.verification.LoginSettings;
import com.superagent.platform.sms.SmsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Per-company login configuration: sign-in method switches, SMS provider/sign/template and verification limits. */
@Service
public class LoginSettingsService implements LoginPolicy {

    private static final Logger log = LoggerFactory.getLogger(LoginSettingsService.class);

    private final SystemSettingStore store;
    private final SmsService smsService;
    private final AuditService audit;

    public LoginSettingsService(SystemSettingStore store, SmsService smsService, AuditService audit) {
        this.store = store;
        this.smsService = smsService;
        this.audit = audit;
    }

    public LoginSettingsDto get() {
        Map<String, String> all = store.all();
        SmsConfig sms = smsService.config().orElse(null);
        boolean credsSet = sms != null && notBlank(sms.accessKeyId()) && notBlank(sms.accessKeySecret());
        return new LoginSettingsDto(
                LoginSettings.passwordEnabled(all),
                LoginSettings.phoneEnabled(all),
                LoginSettings.smsProvider(all),
                sms == null ? "" : nullToEmpty(sms.signName()),
                sms == null ? "" : nullToEmpty(sms.loginTemplateCode()),
                null,
                null,
                credsSet,
                LoginSettings.codeTtlMinutes(all),
                LoginSettings.resendIntervalSeconds(all),
                LoginSettings.dailyLimit(all));
    }

    public LoginOptionsDto options() {
        Map<String, String> all = store.all();
        return new LoginOptionsDto(LoginSettings.passwordEnabled(all), LoginSettings.phoneEnabled(all));
    }

    public LoginSettingsDto update(LoginSettingsDto request, String actor) {
        Map<String, String> all = store.all();
        boolean oldPw = LoginSettings.passwordEnabled(all);
        boolean oldPh = LoginSettings.phoneEnabled(all);
        String oldProvider = LoginSettings.smsProvider(all);
        int oldTtl = LoginSettings.codeTtlMinutes(all);
        int oldResend = LoginSettings.resendIntervalSeconds(all);
        int oldDaily = LoginSettings.dailyLimit(all);

        boolean nextPw = request.passwordEnabled() != null ? request.passwordEnabled() : oldPw;
        boolean nextPh = request.phoneEnabled() != null ? request.phoneEnabled() : oldPh;
        if (!nextPw && !nextPh) {
            throw new IllegalArgumentException("不能同时关闭密码登录和手机验证码登录，至少保留一种登录方式");
        }

        String nextProvider = request.smsProvider() != null
                ? LoginSettings.checkSmsProvider(request.smsProvider()) : oldProvider;
        int nextTtl = request.codeTtlMinutes() != null
                ? LoginSettings.checkCodeTtlMinutes(request.codeTtlMinutes()) : oldTtl;
        int nextResend = request.resendIntervalSeconds() != null
                ? LoginSettings.checkResendIntervalSeconds(request.resendIntervalSeconds()) : oldResend;
        int nextDaily = request.dailyLimit() != null
                ? LoginSettings.checkDailyLimit(request.dailyLimit()) : oldDaily;

        SmsConfig prevSms = smsService.config().orElse(null);
        String oldSign = prevSms == null ? "" : nullToEmpty(prevSms.signName());
        String oldTpl = prevSms == null ? "" : nullToEmpty(prevSms.loginTemplateCode());
        String oldAkId = prevSms == null ? "" : nullToEmpty(prevSms.accessKeyId());
        String oldAkSecret = prevSms == null ? "" : nullToEmpty(prevSms.accessKeySecret());

        String nextSign = request.signName() != null ? request.signName().strip() : oldSign;
        String nextTpl = request.loginTemplateCode() != null ? request.loginTemplateCode().strip() : oldTpl;
        String nextAkId = notBlank(request.accessKeyId()) ? request.accessKeyId().strip() : oldAkId;
        String nextAkSecret = notBlank(request.accessKeySecret()) ? request.accessKeySecret().strip() : oldAkSecret;

        if (request.passwordEnabled() != null && nextPw != oldPw) {
            store.put(LoginSettings.PASSWORD_ENABLED, String.valueOf(nextPw));
        }
        if (request.phoneEnabled() != null && nextPh != oldPh) {
            store.put(LoginSettings.PHONE_ENABLED, String.valueOf(nextPh));
        }
        if (request.smsProvider() != null && !Objects.equals(nextProvider, oldProvider)) {
            store.put(LoginSettings.SMS_PROVIDER, nextProvider);
        }
        if (request.codeTtlMinutes() != null && nextTtl != oldTtl) {
            store.put(LoginSettings.CODE_TTL_MINUTES, String.valueOf(nextTtl));
        }
        if (request.resendIntervalSeconds() != null && nextResend != oldResend) {
            store.put(LoginSettings.RESEND_INTERVAL_SECONDS, String.valueOf(nextResend));
        }
        if (request.dailyLimit() != null && nextDaily != oldDaily) {
            store.put(LoginSettings.DAILY_LIMIT, String.valueOf(nextDaily));
        }

        boolean signChanged = request.signName() != null && !Objects.equals(nextSign, oldSign);
        boolean tplChanged = request.loginTemplateCode() != null && !Objects.equals(nextTpl, oldTpl);
        boolean akIdChanged = notBlank(request.accessKeyId()) && !Objects.equals(nextAkId, oldAkId);
        boolean akSecretChanged = notBlank(request.accessKeySecret()) && !Objects.equals(nextAkSecret, oldAkSecret);
        if (signChanged || tplChanged || akIdChanged || akSecretChanged) {
            smsService.save(new SmsConfig(nextAkId, nextAkSecret, nextSign, nextTpl));
        }

        audit.recordChange(actor, "login", "passwordEnabled", oldPw, nextPw);
        audit.recordChange(actor, "login", "phoneEnabled", oldPh, nextPh);
        audit.recordChange(actor, "login", "smsProvider", oldProvider, nextProvider);
        audit.recordChange(actor, "login", "codeTtlMinutes", oldTtl, nextTtl);
        audit.recordChange(actor, "login", "resendIntervalSeconds", oldResend, nextResend);
        audit.recordChange(actor, "login", "dailyLimit", oldDaily, nextDaily);
        audit.recordChange(actor, "login", "signName", oldSign, nextSign);
        audit.recordChange(actor, "login", "loginTemplateCode", oldTpl, nextTpl);
        if (akIdChanged || akSecretChanged) {
            audit.recordChange(actor, "login", "smsCredentials", "previous", "updated");
        }
        return get();
    }

    @Override
    public boolean passwordEnabled() {
        return LoginSettings.passwordEnabled(store.all());
    }

    @Override
    public boolean phoneEnabled() {
        return LoginSettings.phoneEnabled(store.all());
    }

    @Override
    public Duration codeTtl() {
        return LoginSettings.codeTtl(store.all());
    }

    @Override
    public Duration resendInterval() {
        return LoginSettings.resendInterval(store.all());
    }

    @Override
    public int dailyLimit() {
        return LoginSettings.dailyLimit(store.all());
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
