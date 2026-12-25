package com.superagent.knowledge;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Search limits: defaults when unset, clamped when saved, unknown vector modes fall back to keyword first. */
class KnowledgeSearchSettingsTest {

    private final KnowledgeSearchSettings settings = new KnowledgeSearchSettings(Embeddings.settings());

    @Test
    void defaultsWhenUnsetAndASavedValueComesBack() {
        assertThat(settings.current()).isEqualTo(KnowledgeSearchSettings.DEFAULTS);

        settings.save(new KnowledgeSearchSettings.Settings("always", 20, 500, 5, true));

        assertThat(settings.current())
                .isEqualTo(new KnowledgeSearchSettings.Settings("always", 20, 500, 5, true));
        assertThat(KnowledgeSearchSettings.DEFAULTS.rerank()).isFalse();
    }

    @Test
    void outOfRangeValuesAreClampedAndAnUnknownVectorModeIsAuto() {
        KnowledgeSearchSettings.Settings saved =
                settings.save(new KnowledgeSearchSettings.Settings("sometimes", 999, 1, 0));

        assertThat(saved.vectorMode()).isEqualTo("auto");
        assertThat(saved.maxHits()).isEqualTo(50);
        assertThat(saved.snippetChars()).isEqualTo(80);
        assertThat(saved.maxPerRound()).isEqualTo(1);
    }
}
