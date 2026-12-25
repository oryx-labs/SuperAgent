package com.superagent.api.file;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * File storage for the admin page. {@code active} is the channel new files go to, {@code activeType} its kind.
 * {@code providers}: every installed kind with its settings, filled in from its most recent channel (secrets are
 * never sent back, only whether one is {@code set}). {@code channels}: every place content has been kept — a kind
 * plus a fixed location; files remember theirs, so earlier channels stay readable.
 */
public record FileStorageDto(String active, String activeType, List<Provider> providers, List<Channel> channels,
                             long storedBytes, long trashedBytes, int trashRetentionDays, Migration migration) {

    public FileStorageDto(String active, String activeType, List<Provider> providers, List<Channel> channels) {
        this(active, activeType, providers, channels, 0, 0, 30, null);
    }

    public record Provider(String type, String label, List<Field> fields) {
    }

    public record Field(String key, String label, boolean secret, boolean required, String placeholder, String value,
                        boolean set, boolean locates) {
    }

    /**
     * {@code location}: the settings that say where (endpoint, bucket, prefix…); {@code files} / {@code bytes} are
     * the live files in it, {@code trashFiles} / {@code trashBytes} the deleted ones still kept there.
     * {@code removable}: it isn't the active or local channel and no file refers to it any more.
     */
    public record Channel(String id, String type, Map<String, String> location, boolean active, long files,
                          Instant createdAt, long bytes, long trashFiles, long trashBytes, boolean removable) {
        public Channel(String id, String type, Map<String, String> location, boolean active, long files,
                       Instant createdAt) {
            this(id, type, location, active, files, createdAt, 0, 0, 0, false);
        }
    }

    /** One run of moving files from an earlier channel to the active one; {@code status}: running | done | failed. */
    public record Migration(String id, String from, String to, String status, long total, long moved, long failed,
                            String lastError, String startedBy, Instant startedAt, Instant finishedAt) {
    }
}
