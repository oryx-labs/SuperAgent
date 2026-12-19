package com.superagent.media;

import com.superagent.core.file.WorkFile;
import com.superagent.core.file.WorkFileKind;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.usage.UsageContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Audio and video files are transcribed for the knowledge index only when the company switches it on. */
class MediaFileTextTest {

    @TempDir
    Path tmp;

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
    void transcribesMediaOnlyWhenTheSwitchIsOnAndBooksItToTheFilesOwner() throws Exception {
        Path mp3 = Files.write(tmp.resolve("会议.mp3"), new byte[]{1, 2, 3});
        Transcriber transcriber = mock(Transcriber.class);
        when(transcriber.transcribeStored(anyString(), any(InputStream.class), nullable(String.class),
                any(UsageContext.class)))
                .thenReturn(new Transcriber.Result(List.of(new Transcriber.Segment(0, 5, "今天讨论上线")), 5, 0.015));
        MediaFileText text = new MediaFileText(transcriber);
        text.setSettings(settings);

        assertThat(text.text(file("会议.mp3"), mp3)).as("off by default: no call, no cost").isEmpty();
        verifyNoInteractions(transcriber);

        settings.save(new MediaSettings.Settings(false, 60, true));
        assertThat(text.text(file("会议.mp3"), mp3)).contains("今天讨论上线\n");
        ArgumentCaptor<UsageContext> usage = ArgumentCaptor.forClass(UsageContext.class);
        verify(transcriber).transcribeStored(anyString(), any(InputStream.class), nullable(String.class),
                usage.capture());
        assertThat(usage.getValue().user()).isEqualTo("bob");
        assertThat(usage.getValue().source()).isEqualTo(UsageContext.SOURCE_TRANSCRIBE);
        assertThat(usage.getValue().agentId()).isEqualTo("dev");

        assertThat(text.text(file("报告.pdf"), mp3)).as("not media: nothing to transcribe").isEmpty();
    }

    @Test
    void aTranscriptionThatCannotRunLeavesTheFileToBeIndexedByName() throws Exception {
        settings.save(new MediaSettings.Settings(false, 60, true));
        Path mp3 = Files.write(tmp.resolve("录音.mp3"), new byte[]{1});
        Transcriber transcriber = mock(Transcriber.class);
        when(transcriber.transcribeStored(anyString(), any(InputStream.class), nullable(String.class),
                any(UsageContext.class)))
                .thenThrow(new IllegalStateException("no key"));
        MediaFileText text = new MediaFileText(transcriber);
        text.setSettings(settings);

        assertThat(text.text(file("录音.mp3"), mp3)).isEmpty();
    }

    private static WorkFile file(String name) {
        return new WorkFile("f1", name, WorkFileKind.OTHER, "audio/mpeg", 3, WorkFile.INTERNAL, "f1", "bob", "dev",
                "t1", WorkFile.ORIGIN_CHAT, false, Instant.now(), Instant.now(), List.of(), WorkFile.TAGS_PENDING);
    }
}
