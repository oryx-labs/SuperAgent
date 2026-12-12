package com.superagent.platform.integration;

import com.superagent.core.error.NotFoundException;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.platform.settings.SettingsService;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Auto takes the transport a channel has; an unsupported choice is refused rather than silently disabling it. */
class ChannelModeServiceTest {

    private final Map<String, String> settings = new HashMap<>();

    private final SystemSettingStore store = new SystemSettingStore() {
        @Override
        public Map<String, String> all() {
            return new HashMap<>(settings);
        }

        @Override
        public void put(String key, String value) {
            settings.put(key, value);
        }
    };

    private final ChannelModeService modes = new ChannelModeService(store, event -> { });

    @Test
    void autoTakesTheOnlyTransportEachChannelHas() {
        assertThat(modes.effectiveMode(IntegrationService.FEISHU)).isEqualTo(ChannelModeService.LONG);
        assertThat(modes.effectiveMode(IntegrationService.DINGTALK)).isEqualTo(ChannelModeService.LONG);
        assertThat(modes.effectiveMode(IntegrationService.WECOM)).isEqualTo(ChannelModeService.WEBHOOK);
        assertThat(modes.mode(IntegrationService.FEISHU)).isEqualTo(ChannelModeService.AUTO);
    }

    @Test
    void aSavedModeIsHonouredAndPublished() {
        boolean[] published = {false};
        ChannelModeService service = new ChannelModeService(store, event -> published[0] = true);

        service.setMode(IntegrationService.DINGTALK, " long ");

        assertThat(service.mode(IntegrationService.DINGTALK)).isEqualTo(ChannelModeService.LONG);
        assertThat(service.longConnection(IntegrationService.DINGTALK)).isTrue();
        assertThat(published[0]).isTrue();
        assertThat(settings).containsEntry("integration.dingtalk.mode", "long");
    }

    @Test
    void aModeWithoutATransportIsRefused() {
        assertThatThrownBy(() -> modes.setMode(IntegrationService.WECHAT_MP, ChannelModeService.LONG))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("webhook");
        assertThatThrownBy(() -> modes.setMode(IntegrationService.WECOM, ChannelModeService.LONG))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> modes.setMode("telegram", ChannelModeService.LONG))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void aPublicAddressPicksTheCallbackTransportWhenTheChannelHasBoth() {
        settings.put(SettingsService.PUBLIC_URL, "https://ai.example.com");
        assertThat(modes.effectiveMode(IntegrationService.FEISHU)).isEqualTo(ChannelModeService.WEBHOOK);
        assertThat(modes.supportedModes(IntegrationService.FEISHU))
                .containsExactly(ChannelModeService.AUTO, ChannelModeService.LONG, ChannelModeService.WEBHOOK);
        assertThat(modes.longConnection(IntegrationService.FEISHU)).isFalse();
    }
}
