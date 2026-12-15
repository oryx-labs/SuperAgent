package com.superagent.event;

import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.EventSourceStore;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Whether a message's sender is someone the company knows: their channel account is linked to an employee. A message
 * from anyone else stays untrusted — it may be a stranger, a shared group account, or a compromised one.
 */
@Service
public class SenderVerifier {

    private final EventSourceStore sources;

    public SenderVerifier(EventSourceStore sources) {
        this.sources = sources;
    }

    /** The employee the sender's channel account belongs to, when it is linked. */
    public Optional<String> owner(String sourceType, String senderExternalId) {
        if (sourceType == null || senderExternalId == null || senderExternalId.isBlank()) {
            return Optional.empty();
        }
        return sources.list().stream()
                .filter(s -> sourceType.equals(s.type()))
                .filter(s -> senderExternalId.equals(s.ownerExternalId()))
                .map(EventSource::owner)
                .findFirst();
    }

    /** Only a verified colleague (or the owner themselves) may start work without a person confirming first. */
    public boolean trusted(String sourceType, String senderExternalId) {
        return owner(sourceType, senderExternalId).isPresent();
    }
}
