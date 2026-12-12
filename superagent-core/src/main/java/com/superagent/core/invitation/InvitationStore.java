package com.superagent.core.invitation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Invitations of the current company; the accepting request has no company yet, so the token lookup is global. */
public interface InvitationStore {

    record CompanyInvitation(String companyId, Invitation invitation) {
    }

    Invitation save(Invitation invitation);

    Optional<Invitation> find(String id);

    /** Across companies: the token is what says which company the person is joining. */
    Optional<CompanyInvitation> findByHashGlobal(String tokenHash);

    /** Still open (not accepted, not expired), newest first. */
    List<Invitation> listOpen(Instant now);

    void delete(String id);
}
