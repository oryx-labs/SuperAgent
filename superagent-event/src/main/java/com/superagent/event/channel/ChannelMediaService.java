package com.superagent.event.channel;

import com.superagent.core.channel.ChannelAttachment;
import com.superagent.core.channel.ChannelAttachmentStore;
import com.superagent.core.file.WorkFile;
import com.superagent.core.usage.UsageContext;
import com.superagent.files.FileService;
import com.superagent.media.MediaSettings;
import com.superagent.media.Transcriber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Puts a message's media into Files and keeps the reference. Content already stored is reused by hash; a file the
 * Files limit refuses is recorded as skipped with its reason, and the message itself is never held up.
 */
@Service
public class ChannelMediaService {

    private static final Logger log = LoggerFactory.getLogger(ChannelMediaService.class);

    private final ChannelAttachmentStore attachments;
    private final FileService files;
    /** Voice messages are transcribed when the company has a speech key; null elsewhere. */
    private Transcriber transcriber;
    /** On demand by default: channel voice messages are transcribed only after an agent asks (audio_transcribe). */
    private MediaSettings mediaSettings;

    public ChannelMediaService(ChannelAttachmentStore attachments, FileService files) {
        this.attachments = attachments;
        this.files = files;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTranscriber(Transcriber transcriber) {
        this.transcriber = transcriber;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setMediaSettings(MediaSettings mediaSettings) {
        this.mediaSettings = mediaSettings;
    }

    public ChannelAttachment save(String owner, String channel, String messageId, String externalKey,
                                  String name, String mimeType, byte[] bytes) {
        ChannelAttachment existing = attachments.find(channel, messageId, externalKey).orElse(null);
        if (existing != null && ChannelAttachment.SAVED.equals(existing.status())) {
            return existing;
        }
        String cleanName = name == null || name.isBlank() ? "附件" : name;
        String hash = sha256(bytes);
        String fileId = attachments.findByHash(hash).map(ChannelAttachment::fileId).orElse(null);
        String status = ChannelAttachment.SAVED;
        String error = null;
        if (fileId == null) {
            try {
                WorkFile file = files.saveStream(
                        new FileService.Origin(owner, null, null, null, null, WorkFile.ORIGIN_CHAT),
                        cleanName, new ByteArrayInputStream(bytes), null, null);
                fileId = file.id();
            } catch (IllegalArgumentException e) {
                status = ChannelAttachment.SKIPPED;
                error = e.getMessage();
            } catch (RuntimeException e) {
                status = ChannelAttachment.FAILED;
                error = e.getMessage();
                log.warn("channel attachment {} from {} could not be stored: {}", cleanName, channel, e.getMessage());
            }
        }
        ChannelAttachment saved = ChannelAttachment.of(owner, channel, messageId, externalKey, cleanName,
                mimeType, bytes.length, fileId, hash, status, error);
        attachments.save(saved);
        return transcribe(saved, bytes);
    }

    /** A voice message's words, kept as a derived result on the attachment; other files pass through. */
    private ChannelAttachment transcribe(ChannelAttachment attachment, byte[] bytes) {
        boolean auto = mediaSettings != null && mediaSettings.current().autoChannel();
        if (!auto || transcriber == null || !ChannelAttachment.SAVED.equals(attachment.status())
                || attachment.mimeType() == null || !attachment.mimeType().startsWith("audio/")) {
            return attachment;
        }
        try {
            Transcriber.Result result = transcriber.transcribeStored(attachment.name(),
                    new ByteArrayInputStream(bytes), null,
                    new UsageContext(attachment.owner(), UsageContext.SOURCE_TRANSCRIBE, null, null, null, null,
                            null, null, null));
            String text = result.text();
            if (text == null || text.isBlank()) {
                return attachment;
            }
            ChannelAttachment transcribed = attachment.withTranscript(text);
            attachments.save(transcribed);
            return transcribed;
        } catch (Exception e) {
            log.warn("channel audio {} could not be transcribed: {}", attachment.name(), e.getMessage());
            return attachment;
        }
    }

    static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }
}
