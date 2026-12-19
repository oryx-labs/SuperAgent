package com.superagent.core.file;

/**
 * Who may see or change a work file. The one rule for it: file reads and downloads, changes, and knowledge search
 * hits that point at a file all ask here, so a hit never becomes a way around the file's visibility.
 */
public interface FileAccess {

    /** Whether {@code user} may see the file: its owner, the people of its Agent, or those who reach it by a project. */
    boolean canRead(String fileId, String user);

    /** Whether {@code user} may rename, delete or re-index the file: its owner, or the owner of its Agent. */
    boolean canManage(String fileId, String user);
}
