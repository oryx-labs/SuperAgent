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

    // Needed when the switch is turned on: at least one SSO method must actually be usable. Without the service we
    // refuse rather than save a configuration nobody can sign in with.
    private com.superagent.platform.sso.SsoService sso; // null in unit tests that never enable SSO

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSso(com.superagent.platform.sso.SsoService sso) {
        this.sso = sso;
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
                LoginSettings.dailyLimit(all),
                LoginSettings.ssoForced(all),
                LoginSettings.mfaForced(all));
    }

    public LoginOptionsDto options() {
        Map<String, String> all = store.all();
        boolean forced = LoginSettings.ssoForced(all);
        return new LoginOptionsDto(LoginSettings.passwordEnabled(all) && !forced,
                LoginSettings.phoneEnabled(all) && !forced);
    }

    public LoginSettingsDto update(LoginSettingsDto request, String actor) {
        Map<String, String> all = store.all();
        boolean oldPw = LoginSettings.passwordEnabled(all);
        boolean oldPh = LoginSettings.phoneEnabled(all);
        boolean oldForced = LoginSettings.ssoForced(all);
        boolean oldMfaForced = LoginSettings.mfaForced(all);
        String oldProvider = LoginSettings.smsProvider(all);
        int oldTtl = LoginSettings.codeTtlMinutes(all);
        int oldResend = LoginSettings.resendIntervalSeconds(all);
        int oldDaily = LoginSettings.dailyLimit(all);

        boolean nextPw = request.passwordEnabled() != null ? request.passwordEnabled() : oldPw;
        boolean nextPh = request.phoneEnabled() != null ? request.phoneEnabled() : oldPh;
        boolean nextForced = request.ssoForced() != null ? request.ssoForced() : oldForced;
        boolean nextMfaForced = request.mfaForced() != null ? request.mfaForced() : oldMfaForced;
        if (nextForced && !oldForced) {
            // Fail closed: switching everyone to SSO-only without a working provider would lock the company out.
            if (sso == null) {
                throw new IllegalStateException("SSO 服务不可用，暂时不能开启强制 SSO");
            }
            if (sso.providers(com.superagent.core.tenant.TenantContext.require()).isEmpty()) {
                throw new IllegalArgumentException("请先配置至少一种 SSO 登录方式（企业微信 / 飞书 / 钉钉 / OIDC）");
            }
        }
        if (!nextPw && !nextPh && !nextForced) {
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
        if (request.ssoForced() != null && nextForced != oldForced) {
            store.put(LoginSettings.SSO_FORCED, String.valueOf(nextForced));
        }
        if (request.mfaForced() != null && nextMfaForced != oldMfaForced) {
            store.put(LoginSettings.MFA_FORCED, String.valueOf(nextMfaForced));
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
        audit.recordChange(actor, "login", "ssoForced", oldForced, nextForced);
        audit.recordChange(actor, "login", "mfaForced", oldMfaForced, nextMfaForced);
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
        Map<String, String> all = store.all();
        return LoginSettings.passwordEnabled(all) && !LoginSettings.ssoForced(all);
    }

    /** Whether a second factor is required for everyone in this company. */
    public boolean mfaForced() {
        return LoginSettings.mfaForced(store.all());
    }

    @Override
    public boolean phoneEnabled() {
        Map<String, String> all = store.all();
        return LoginSettings.phoneEnabled(all) && !LoginSettings.ssoForced(all);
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
