package com.superagent.platform.provider;

import com.superagent.core.chat.RunCredential;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.provider.ProviderCatalog;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.platform.settings.SettingsService;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Whether a CLI process may be given the company's API Key directly. A CLI whose protocol the model gateway proxies
 * (Anthropic, OpenAI) gets a short-lived run token instead — the Key stays on the control plane. The rest (Gemini,
 * CodeBuddy, MiniMax, Qoder) would carry the Key in their own environment, where the gateway's limits and metering
 * don't reach it: refused unless the company explicitly allows it ({@code model.allow-cli-company-key}, a
 * single-machine install). An admin-configured CodeBuddy key in the API Keys pool is itself that explicit consent.
 */
@Component
public class CliKeyPolicy {

    private final SystemSettingStore store;

    public CliKeyPolicy(SystemSettingStore store) {
        this.store = store;
    }

    public boolean allowCliCompanyKey() {
        return "true".equals(store.all().get(SettingsService.ALLOW_CLI_COMPANY_KEY));
    }

    /** Throws when {@code credential} would hand the company Key to a CLI the gateway doesn't proxy. */
    public void check(String cli, RunCredential credential) {
        if (credential == null || credential.apiKey() == null || credential.apiKey().isBlank()) {
            return;
        }
        if (gatewayProxied(cli) || allowCliCompanyKey() || explicitlyPooledCodeBuddy(cli, credential)) {
            return;
        }
        throw new ForbiddenException("这个 CLI（" + cli + "）的模型请求不经过模型网关，运行它会把公司 API Key 直接放进进程。"
                + "请换用走网关的模型，或在「系统设置 → 公司」开启「允许 CLI 直接持有公司 Key」（只建议单机自用部署）。");
    }

    /**
     * An admin who added a CodeBuddy-specific key in the API Keys page has explicitly authorised handing that key
     * to the CodeBuddy CLI — the shared pool only returns one for {@code codebuddy} if such a key was configured.
     */
    private static boolean explicitlyPooledCodeBuddy(String cli, RunCredential credential) {
        return "codebuddy".equals(cli) && credential.id() != null && credential.id().startsWith("pool:");
    }

    /** Whether the gateway proxies this CLI's protocol: its runs get a run token, never the Key. */
    public static boolean gatewayProxied(String cli) {
        return cli != null && ProviderCatalog.find(cli.strip().toLowerCase(Locale.ROOT))
                .map(e -> e.access().protocol())
                .filter(p -> ProviderCatalog.ANTHROPIC.equals(p) || ProviderCatalog.OPENAI.equals(p)
                        || ProviderCatalog.GEMINI.equals(p))
                .isPresent();
    }
}
