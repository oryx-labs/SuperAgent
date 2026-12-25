package com.superagent.api.file;

/** Request bodies for moving a storage channel's files and setting the trash retention. */
public final class FileStorageRequests {

    private FileStorageRequests() {
    }

    /** Moves the files of {@code from} to the active channel. */
    public record StartMigration(String from) {
    }

    /** Days a deleted file stays in the trash before it is purged; 0 keeps it for good. */
    public record TrashRetention(Integer days) {
    }
}
