package com.superagent.platform.settings;

import com.superagent.api.settings.LoginSettingsDto;
import com.superagent.core.connector.ConnectorCredential;
import com.superagent.core.connector.ConnectorCredentialStore;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.sms.AliyunSmsProvider;
import com.superagent.platform.sms.SmsProviders;
import com.superagent.platform.sms.SmsService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginSettingsServiceTest {

    @Test
    void defaultsIsolationAuditLogAndRejectsBothDisabled() {
        Map<String, Map<String, String>> settingsByCompany = new HashMap<>();
        SystemSettingStore settingStore = new SystemSettingStore() {
            @Override
            public Map<String, String> all() {
                return Map.copyOf(settingsByCompany.computeIfAbsent(TenantContext.require(), k -> new HashMap<>()));
            }

            @Override
            public void put(String key, String value) {
                Map<String, String> m = settingsByCompany.computeIfAbsent(TenantContext.require(), k -> new HashMap<>());
                if (value == null) m.remove(key); else m.put(key, value);
            }
        };

        Map<String, ConnectorCredential> credsByCompany = new HashMap<>();
        ConnectorCredentialStore credStore = new ConnectorCredentialStore() {
            @Override
            public Optional<ConnectorCredential> find(String connectorId, String owner) {
                return Optional.ofNullable(credsByCompany.get(TenantContext.require() + ":" + connectorId + ":" + owner));
            }

            @Override
            public List<ConnectorCredential> list(String connectorId) {
                return List.of();
            }

            @Override
            public ConnectorCredential save(ConnectorCredential credential) {
                credsByCompany.put(TenantContext.require() + ":" + credential.connectorId() + ":" + credential.owner(), credential);
                return credential;
            }

            @Override
            public void delete(String connectorId, String owner) {
                credsByCompany.remove(TenantContext.require() + ":" + connectorId + ":" + owner);
            }

            @Override
            public void deleteAll(String connectorId) {
            }
            @Override public void deleteByOwner(String owner) { }
        };

        Map<String, List<com.superagent.core.audit.AuditEvent>> auditByCompany = new HashMap<>();
        AuditService auditService = new AuditService(new com.superagent.core.audit.AuditEventStore() {
            @Override
            public void append(com.superagent.core.audit.AuditEvent event) {
                auditByCompany.computeIfAbsent(TenantContext.require(), k -> new ArrayList<>()).add(0, event);
            }

            @Override
            public AuditPage query(com.superagent.core.audit.AuditQuery q) {
                List<com.superagent.core.audit.AuditEvent> all = auditByCompany.getOrDefault(TenantContext.require(), List.of());
                List<com.superagent.core.audit.AuditEvent> hit = all.stream()
                        .filter(e -> q.actions() == null || q.actions().isEmpty() || q.actions().contains(e.action()))
                        .toList();
                return new AuditPage(hit, hit.size(), Math.max(1, q.page()), Math.max(1, q.size()));
            }
        });

        String testKey = Base64.getEncoder().encodeToString(new byte[32]);
        SmsProviders smsProviders = new SmsProviders(List.of(new AliyunSmsProvider()));
        SmsService smsService = new SmsService(credStore, new SecretCipher(testKey, "unused"), smsProviders);
        LoginSettingsService service = new LoginSettingsService(settingStore, smsService, smsProviders, auditService);

        TenantContext.run("acme", () -> {
            LoginSettingsDto def = service.get();
            assertThat(def.passwordEnabled()).isTrue();
            assertThat(def.phoneEnabled()).isFalse();
            assertThat(def.smsProvider()).isEqualTo("aliyun");
            assertThat(def.codeTtlMinutes()).isEqualTo(5);
            assertThat(def.resendIntervalSeconds()).isEqualTo(60);
            assertThat(def.dailyLimit()).isEqualTo(10);

            assertThatThrownBy(() -> service.update(new LoginSettingsDto(
                    false, false, null, null, null, null, null, null, null, null, null), "alice"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("不能同时关闭");

            LoginSettingsDto updated = service.update(new LoginSettingsDto(
                    true, true, "aliyun", "AcmeSign", "SMS_999", "AK_1", "SK_1", null, 10, 90, 15), "alice");
            assertThat(updated.phoneEnabled()).isTrue();
            assertThat(updated.signName()).isEqualTo("AcmeSign");
            assertThat(updated.loginTemplateCode()).isEqualTo("SMS_999");
            assertThat(updated.smsCredentialsSet()).isTrue();
            assertThat(updated.accessKeyId()).isNull();
            assertThat(updated.accessKeySecret()).isNull();
            assertThat(service.codeTtl()).isEqualTo(Duration.ofMinutes(10));
            assertThat(service.resendInterval()).isEqualTo(Duration.ofSeconds(90));
            assertThat(service.dailyLimit()).isEqualTo(15);
            assertThat(auditByCompany.get("acme")).extracting(com.superagent.core.audit.AuditEvent::action)
                    .contains("login.update");
            assertThat(auditByCompany.get("acme")).anySatisfy(e -> {
                assertThat(e.action()).isEqualTo("login.update");
                assertThat(e.targetId()).isEqualTo("phoneEnabled");
                assertThat(e.actor()).isEqualTo("alice");
                assertThat(e.detail()).contains("false → true");
            });

            assertThat(def.ssoForced()).isFalse();
            // Fail closed: without the SSO service the switch cannot be turned on at all.
            assertThatThrownBy(() -> service.update(new LoginSettingsDto(
                    true, true, null, null, null, null, null, null, null, null, null, true), "alice"))
                    .isInstanceOf(IllegalStateException.class);
            // Turning it on needs a usable SSO provider; with none configured the save is refused.
            service.setSso(new com.superagent.platform.sso.SsoService(null, null, null, null) {
                @Override public List<com.superagent.api.sso.SsoProviderDto> providers(String companyId) {
                    return List.of();
                }
            });
            assertThatThrownBy(() -> service.update(new LoginSettingsDto(
                    true, true, null, null, null, null, null, null, null, null, null, true), "alice"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("SSO");

            // With one configured, password and phone may both be off: only SSO gets in.
            service.setSso(new com.superagent.platform.sso.SsoService(null, null, null, null) {
                @Override public List<com.superagent.api.sso.SsoProviderDto> providers(String companyId) {
                    return List.of(new com.superagent.api.sso.SsoProviderDto("oidc", "SSO"));
                }
            });
            LoginSettingsDto forced = service.update(new LoginSettingsDto(
                    false, false, null, null, null, null, null, null, null, null, null, true), "alice");
            assertThat(forced.ssoForced()).isTrue();
            assertThat(service.options().passwordEnabled()).isFalse();
            assertThat(service.options().phoneEnabled()).isFalse();
            assertThat(service.passwordEnabled()).isFalse();
            assertThat(service.phoneEnabled()).isFalse();

            // Company-wide second factor: nobody is refused a sign-in for lacking one; they set it up then.
            assertThat(def.mfaForced()).isFalse();
            LoginSettingsDto withMfa = service.update(new LoginSettingsDto(
                    null, null, null, null, null, null, null, null, null, null, null, null, true), "alice");
            assertThat(withMfa.mfaForced()).isTrue();
            assertThat(auditByCompany.get("acme")).anySatisfy(e -> {
                assertThat(e.action()).isEqualTo("login.update");
                assertThat(e.targetId()).isEqualTo("mfaForced");
                assertThat(e.actor()).isEqualTo("alice");
            });
        });

        TenantContext.run("other", () -> {
            LoginSettingsDto other = service.get();
            assertThat(other.phoneEnabled()).isFalse();
            assertThat(other.signName()).isEmpty();
            assertThat(other.phoneEnabled()).isFalse();
        });
    }
}
