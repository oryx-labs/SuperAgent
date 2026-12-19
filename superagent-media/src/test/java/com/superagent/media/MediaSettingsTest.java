package com.superagent.media;

import com.superagent.core.settings.SystemSettingStore;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Transcription settings: on-demand by default, the length cap is kept in range. */
class MediaSettingsTest {

    private final Map<String, String> values = new HashMap<>();
    private final MediaSettings settings = new MediaSettings(new SystemSettingStore() {
        @Override
        public Map<String, String> all() {
            return Map.copyOf(values);
        }

        @Override
        public void put(String key, String value) {
            if (value == null) {
                values.remove(key);
            } else {
                values.put(key, value);
            }
        }
    });

    @Test
    void offByDefaultAndALengthCapIsKeptInRange() {
        assertThat(settings.current()).isEqualTo(MediaSettings.DEFAULTS);
        assertThat(MediaSettings.DEFAULTS.autoChannel()).isFalse();

        assertThat(settings.save(new MediaSettings.Settings(true, 9999)).maxMinutes()).isEqualTo(600);
        assertThat(settings.save(new MediaSettings.Settings(true, 0)).maxMinutes()).isEqualTo(1);
        assertThat(settings.current()).isEqualTo(new MediaSettings.Settings(true, 1));
    }

    @Test
    void indexingMediaFilesIsOffByDefaultAndKept() {
        assertThat(MediaSettings.DEFAULTS.indexFiles()).isFalse();
        assertThat(settings.save(new MediaSettings.Settings(false, 60, true)).indexFiles()).isTrue();
        assertThat(settings.current().indexFiles()).isTrue();
        assertThat(settings.save(new MediaSettings.Settings(false, 60)).indexFiles()).isFalse();
    }
}
