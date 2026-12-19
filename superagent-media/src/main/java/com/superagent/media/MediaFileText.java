package com.superagent.media;

import com.superagent.core.file.FileExtraText;
import com.superagent.core.file.WorkFile;
import com.superagent.core.usage.UsageContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Audio and video files also go into the built-in knowledge base by their words: with the company's
 * {@code indexFiles} switch on, the file is transcribed while it is indexed, and the minutes are booked to the
 * file's owner. Off by default — every transcription costs money per minute. A file that cannot be transcribed (no
 * key, no ffmpeg, the API refused) is indexed by name only, not failed, so reconciliation does not pay for the
 * attempt again and again.
 */
@Component
public class MediaFileText implements FileExtraText {

    private static final Logger log = LoggerFactory.getLogger(MediaFileText.class);
    private static final Set<String> MEDIA = Set.of("mp3", "wav", "m4a", "aac", "flac", "ogg", "oga", "opus",
            "mp4", "m4v", "mov", "webm", "mkv", "mpeg", "mpga");

    private final Transcriber transcriber;
    private MediaSettings settings; // null in tests: defaults apply (indexing off)

    public MediaFileText(Transcriber transcriber) {
        this.transcriber = transcriber;
    }

    @Autowired(required = false)
    void setSettings(MediaSettings settings) {
        this.settings = settings;
    }

    @Override
    public Optional<String> text(WorkFile file, Path content) throws IOException {
        if (settings == null || !settings.current().indexFiles() || !MEDIA.contains(extension(file.name()))) {
            return Optional.empty();
        }
        try (InputStream in = Files.newInputStream(content)) {
            Transcriber.Result result = transcriber.transcribeStored(file.name(), in, null,
                    new UsageContext(file.owner(), UsageContext.SOURCE_TRANSCRIBE, file.agentId(), file.taskId(),
                            null, Transcriber.PROVIDER, null, null, null));
            String text = result.text();
            return text == null || text.isBlank() ? Optional.empty() : Optional.of(text);
        } catch (RuntimeException e) {
            log.warn("media file {} ({}): no transcript for the index: {}", file.id(), file.name(), e.getMessage());
            return Optional.empty();
        }
    }

    private static String extension(String name) {
        String n = name == null ? "" : name;
        int dot = n.lastIndexOf('.');
        return dot < 0 ? "" : n.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
