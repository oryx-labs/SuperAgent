package com.superagent.platform.org;

import com.superagent.api.org.OrgSyncConflictDto;
import com.superagent.core.error.ConflictException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.org.OrgSyncConflict;
import com.superagent.core.org.OrgSyncConflictStore;
import com.superagent.core.user.User;
import com.superagent.core.user.UserIdentity;
import com.superagent.core.user.UserIdentityStore;
import com.superagent.core.user.UserStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What a directory sync could not settle. A sync records an open conflict once per person and kind; an administrator
 * dismisses it or binds the directory person to an existing account, which also makes later syncs match them.
 */
@Service
public class OrgSyncConflictService {

    public static final String SAME_NAME = "same_name";
    public static final String PHONE_MISMATCH = "phone_mismatch";
    public static final String MANAGER_MISSING = "manager_missing";
    public static final String DEPARTMENT_MISSING = "department_missing";

    private final OrgSyncConflictStore store;
    private final UserStore users;
    private final UserIdentityStore identities;
    private com.superagent.core.audit.AuditRecorder audit; // null in tests: nothing to record

    public OrgSyncConflictService(OrgSyncConflictStore store, UserStore users, UserIdentityStore identities) {
        this.store = store;
        this.users = users;
        this.identities = identities;
    }

    @Autowired(required = false)
    void setAudit(com.superagent.core.audit.AuditRecorder audit) {
        this.audit = audit;
    }

    /** The conflicts still waiting for an administrator, newest first. */
    public List<OrgSyncConflictDto> open() {
        return store.list().stream().filter(c -> OrgSyncConflict.OPEN.equals(c.status()))
                .map(OrgSyncConflictService::dto).toList();
    }

    /** Records a conflict once; a repeated sync leaves the existing open one alone. */
    public void record(String provider, String type, String externalId, String name, String detail) {
        if (externalId == null || store.findOpen(provider, type, externalId).isPresent()) {
            return;
        }
        Instant now = Instant.now();
        store.save(new OrgSyncConflict(UUID.randomUUID().toString(), provider, type, externalId, name,
                clip(detail), OrgSyncConflict.OPEN, null, null, now, now));
    }

    /** A sync is about to detect the provider's conflicts again: open ones are cleared, resolved history stays. */
    public void clearOpen(String provider) {
        store.deleteOpen(provider);
    }

    /**
     * {@code action}: {@code dismiss} (leave the person alone) or {@code bind} (link the external identity to
     * {@code userId}, so later syncs match that account).
     */
    public OrgSyncConflictDto resolve(String id, String action, String userId, String actor) {
        OrgSyncConflict c = store.find(id).orElseThrow(() -> new NotFoundException("Conflict not found: " + id));
        if (!OrgSyncConflict.OPEN.equals(c.status())) {
            throw new ConflictException("This conflict is already resolved");
        }
        String resolution = action == null || action.isBlank() ? "dismiss" : action.strip();
        if ("bind".equals(resolution)) {
            if (userId == null || userId.isBlank()) {
                throw new IllegalArgumentException("Choose an account to bind");
            }
            User user = users.findById(userId)
                    .orElseThrow(() -> new NotFoundException("User not found: " + userId));
            identities.find(c.provider(), c.externalId()).ifPresent(existing -> {
                if (!existing.userId().equals(user.id())) {
                    throw new ConflictException("This external identity is already bound to another account");
                }
            });
            if (identities.find(c.provider(), c.externalId()).isEmpty()) {
                Instant now = Instant.now();
                identities.save(new UserIdentity(user.id(), c.provider(), c.externalId(), c.name(), now, now));
            }
        } else if (!"dismiss".equals(resolution)) {
            throw new IllegalArgumentException("Unknown resolution: " + resolution);
        }
        OrgSyncConflict resolved = c.resolve(resolution, actor, Instant.now());
        store.save(resolved);
        if (audit != null && actor != null) {
            audit.record(actor, "org.conflict.resolve", "org_conflict", c.id(), c.name(),
                    "type=" + c.type() + "; resolution=" + resolution
                            + (userId == null || userId.isBlank() ? "" : "; user=" + userId));
        }
        return dto(resolved);
    }

    private static OrgSyncConflictDto dto(OrgSyncConflict c) {
        return new OrgSyncConflictDto(c.id(), c.type(), c.name(), c.detail(), c.status(), c.createdAt());
    }

    private static String clip(String s) {
        return s == null || s.length() <= 1000 ? s : s.substring(0, 1000);
    }
}
