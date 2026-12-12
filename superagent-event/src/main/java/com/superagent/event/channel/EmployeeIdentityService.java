package com.superagent.event.channel;

import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.channel.EmployeeChannelIdentity;
import com.superagent.core.channel.EmployeeChannelIdentityStore;
import com.superagent.core.security.SecretCipher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;

/** An employee's own channel authorization: stored encrypted, decrypted only when a send needs it. */
@Service
public class EmployeeIdentityService {

    private final EmployeeChannelIdentityStore store;
    private final SecretCipher cipher;
    private AuditRecorder audit; // null in tests

    public EmployeeIdentityService(EmployeeChannelIdentityStore store, SecretCipher cipher) {
        this.store = store;
        this.cipher = cipher;
    }

    @Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    public void save(String owner, String channel, String externalId, String token, String actor) {
        if (owner == null || owner.isBlank() || channel == null || channel.isBlank()) {
            throw new IllegalArgumentException("员工和渠道都要填");
        }
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Token 要填");
        }
        EmployeeChannelIdentity existing = store.find(owner, channel).orElse(null);
        Instant now = Instant.now();
        store.save(new EmployeeChannelIdentity(owner, channel, externalId, cipher.encrypt(token.strip()), true,
                existing == null ? now : existing.createdAt(), now));
        if (audit != null) {
            audit.record(actor, "channel.employee-identity", "user", owner, null, "channel=" + channel);
        }
    }

    public Optional<String> token(String owner, String channel) {
        return store.find(owner, channel).filter(EmployeeChannelIdentity::enabled).flatMap(i -> {
            try {
                String token = cipher.decrypt(i.tokenCipher());
                return token == null || token.isBlank() ? Optional.empty() : Optional.of(token);
            } catch (RuntimeException e) {
                return Optional.empty();
            }
        });
    }

    public void delete(String owner, String channel, String actor) {
        store.delete(owner, channel);
        if (audit != null) {
            audit.record(actor, "channel.employee-identity.delete", "user", owner, null, "channel=" + channel);
        }
    }
}
