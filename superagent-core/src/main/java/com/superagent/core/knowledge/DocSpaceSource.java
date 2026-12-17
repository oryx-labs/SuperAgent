package com.superagent.core.knowledge;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/**
 * A document platform whose selected spaces (folders, knowledge bases) can be pulled into the built-in knowledge base
 * so searches answer locally: nothing is queried per search. Modules contribute sources; the knowledge module's sync
 * job calls them on a schedule, incrementally (a document's {@code marker} changes only when its content did).
 */
public interface DocSpaceSource {

    /** Stored on a sync target; stable, e.g. {@code feishu}. */
    String id();

    /** Shown to administrators. */
    String label();

    /** The spaces this person may choose to sync, as their own authorisation sees them. */
    List<Space> spaces(String owner) throws IOException;

    /** The documents in one space (recursively where the platform nests folders), with each one's change marker. */
    List<DocEntry> list(String owner, String space) throws IOException;

    /** One document's whole text. */
    String read(String owner, String space, DocEntry doc) throws IOException;

    /** A space to sync: {@code id} can be empty for a platform's default space (e.g. a personal root). */
    record Space(String id, String name) {
    }

    /** {@code marker} is compared with the last synced one to skip unchanged documents; {@code null} always re-reads. */
    record DocEntry(String id, String title, String marker, Instant updatedAt) {
    }
}
