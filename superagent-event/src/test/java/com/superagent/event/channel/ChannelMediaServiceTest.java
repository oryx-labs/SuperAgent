package com.superagent.event.channel;

import com.superagent.core.channel.ChannelAttachment;
import com.superagent.core.channel.ChannelAttachmentStore;
import com.superagent.core.file.WorkFile;
import com.superagent.core.usage.UsageContext;
import com.superagent.files.FileService;
import com.superagent.media.Transcriber;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Attachments: stored once in Files, reused by content hash, and a refused file recorded without failing the message. */
class ChannelMediaServiceTest {

    private final Map<String, ChannelAttachment> rows = new HashMap<>();

    private final ChannelAttachmentStore attachments = new ChannelAttachmentStore() {
        @Override
        public Optional<ChannelAttachment> find(String channel, String messageId, String externalKey) {
            return Optional.ofNullable(rows.get(channel + "/" + messageId + "/" + externalKey));
        }

        @Override
        public Optional<ChannelAttachment> findByHash(String sha256) {
            return rows.values().stream()
                    .filter(a -> sha256.equals(a.sha256()) && a.fileId() != null)
                    .findFirst();
        }

        @Override
        public void save(ChannelAttachment attachment) {
            rows.put(attachment.channel() + "/" + attachment.messageId() + "/" + attachment.externalKey(), attachment);
        }
    };

    private final FileService files = mock(FileService.class);
    private final Transcriber transcriber = mock(Transcriber.class);
    private final ChannelMediaService media = new ChannelMediaService(attachments, files);

    private void savesAs(String fileId) {
        WorkFile file = mock(WorkFile.class);
        when(file.id()).thenReturn(fileId);
        when(files.saveStream(any(FileService.Origin.class), anyString(), any(InputStream.class), isNull(), isNull()))
                .thenReturn(file);
    }

    @Test
    void aFileIsStoredAndItsHashKept() {
        savesAs("file-1");

        ChannelAttachment a = media.save("u1", "feishu", "m1", "key-1", "报价.pdf", "application/pdf",
                "hello".getBytes(StandardCharsets.UTF_8));

        assertThat(a.status()).isEqualTo(ChannelAttachment.SAVED);
        assertThat(a.fileId()).isEqualTo("file-1");
        assertThat(a.sha256()).hasSize(64);
        assertThat(rows).hasSize(1);
    }

    @Test
    void theSameContentIsNotStoredTwice() {
        rows.put("feishu/old/key", ChannelAttachment.of("u0", "feishu", "old", "key", "x.pdf", "application/pdf",
                5, "shared", ChannelMediaService.sha256("hello".getBytes(StandardCharsets.UTF_8)),
                ChannelAttachment.SAVED, null));

        ChannelAttachment a = media.save("u1", "feishu", "m2", "key-2", "y.pdf", "application/pdf",
                "hello".getBytes(StandardCharsets.UTF_8));

        assertThat(a.fileId()).isEqualTo("shared");
        verify(files, never()).saveStream(any(), anyString(), any(InputStream.class), isNull(), isNull());
    }

    @Test
    void aFileTheStoreRefusesIsRecordedAsSkipped() {
        when(files.saveStream(any(FileService.Origin.class), anyString(), any(InputStream.class), isNull(), isNull()))
                .thenThrow(new IllegalArgumentException("文件超过 200 MB 上限"));

        ChannelAttachment a = media.save("u1", "feishu", "m3", "key-3", "huge.mp4", "video/mp4", new byte[16]);

        assertThat(a.status()).isEqualTo(ChannelAttachment.SKIPPED);
        assertThat(a.fileId()).isNull();
        assertThat(a.error()).contains("200 MB");
    }

    @Test
    void aRedeliveredMessageKeepsTheAlreadyStoredFile() {
        savesAs("file-1");
        ChannelAttachment first = media.save("u1", "feishu", "m4", "key-4", "a.pdf", "application/pdf",
                "x".getBytes(StandardCharsets.UTF_8));

        ChannelAttachment again = media.save("u1", "feishu", "m4", "key-4", "a.pdf", "application/pdf",
                "x".getBytes(StandardCharsets.UTF_8));

        assertThat(again.id()).isEqualTo(first.id());
    }

    @Test
    void aVoiceMessageIsTranscribedOntoTheAttachmentOnlyWhenAutoIsOn() throws Exception {
        savesAs("file-1");
        media.setTranscriber(transcriber);
        media.setMediaSettings(mediaSettings(true));
        when(transcriber.transcribeStored(anyString(), any(InputStream.class), isNull(), any(UsageContext.class)))
                .thenReturn(new Transcriber.Result(
                        List.of(new Transcriber.Segment(0, 1, "明天发版")), 1.0, 0.0));

        ChannelAttachment a = media.save("u1", "feishu", "m5", "key-5", "语音.amr", "audio/amr", new byte[8]);

        assertThat(a.transcript()).contains("明天发版");
        assertThat(rows.get("feishu/m5/key-5").transcript()).contains("明天发版");
    }

    @Test
    void byDefaultVoiceMessagesAreLeftForOnDemandTranscription() throws Exception {
        savesAs("file-1");
        media.setTranscriber(transcriber);
        media.setMediaSettings(mediaSettings(false));

        ChannelAttachment a = media.save("u1", "feishu", "m5b", "key-5b", "语音.amr", "audio/amr", new byte[8]);

        assertThat(a.transcript()).isNull();
        verify(transcriber, never()).transcribeStored(anyString(), any(InputStream.class), isNull(),
                any(UsageContext.class));
    }

    private static com.superagent.media.MediaSettings mediaSettings(boolean autoChannel) {
        java.util.Map<String, String> values = new java.util.HashMap<>();
        com.superagent.core.settings.SystemSettingStore store =
                new com.superagent.core.settings.SystemSettingStore() {
                    @Override
                    public java.util.Map<String, String> all() {
                        return java.util.Map.copyOf(values);
                    }

                    @Override
                    public void put(String key, String value) {
                        values.put(key, value);
                    }
                };
        com.superagent.media.MediaSettings s = new com.superagent.media.MediaSettings(store);
        s.save(new com.superagent.media.MediaSettings.Settings(autoChannel, 60));
        return s;
    }

    @Test
    void aDocumentIsNotTranscribed() throws Exception {
        savesAs("file-1");
        media.setTranscriber(transcriber);

        media.save("u1", "feishu", "m6", "key-6", "a.pdf", "application/pdf", new byte[8]);

        verify(transcriber, never()).transcribeStored(anyString(), any(InputStream.class), isNull(),
                any(UsageContext.class));
    }
}
