package com.superagent.core.worker;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The platform's Workers and the tokens new ones register with. Not scoped to a company: a shared Worker is the
 * platform's, and a Worker connecting has only its credential, as a person logging in has only their password.
 */
public interface WorkerStore {

    /** A new Worker, with the hash of its credential (the credential itself is never kept). */
    void create(Worker worker, String credentialHash);

    Optional<Worker> find(String id);

    List<Worker> list();

    /** The Worker a credential's hash belongs to. */
    Optional<Worker> byCredentialHash(String hash);

    void setState(String id, Worker.State state);

    /** A new credential for it (the embedded Worker's, made again on every start): the one before stops working. */
    void setCredential(String id, String credentialHash);

    /** It registered again: what it now says about itself. */
    void registered(String id, String name, String isolation, int capacity, String version, String info, Instant at);

    /** The operator's desired isolation level for its runs; null (or blank): follow the platform default. */
    default void setDesiredIsolation(String id, String level) {
    }

    /** It beat or connected: when. */
    void seen(String id, Instant at);

    /** Its record goes: a Worker still online with runs on it is refused before this. */
    void delete(String id);

    /** The registration tokens, oldest first (never their plaintext: only hashes are kept). */
    List<RegistrationToken> registrationTokens();

    Optional<RegistrationToken> registrationToken(String id);

    /** The token a new Worker is registering with: one that is enabled. */
    Optional<RegistrationToken> enabledRegistrationTokenByHash(String hash);

    void createRegistrationToken(RegistrationToken token);

    void updateRegistrationToken(String id, String name, boolean disabled);

    void deleteRegistrationToken(String id);

    /** It registered a Worker (or was used with one): when. */
    void registrationTokenUsed(String id, Instant at);

    /** Employee {@code userId}'s own computers in {@code companyId}, revoked ones too. */
    /** Its owner's options for an employee's own computer, as JSON (empty: none set). */
    Optional<String> options(String id);

    void setOptions(String id, String options);

    default List<Worker> ownedBy(String companyId, String userId) {
        return list().stream().filter(w -> w.personal() && companyId.equals(w.companyId()) && userId.equals(w.ownerId()))
                .toList();
    }
}
