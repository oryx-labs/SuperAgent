package com.superagent.core.sandbox;

import java.util.List;
import java.util.Optional;

/** The current company's persistent sandboxes: one per employee and one per project; see {@link Sandbox}. */
public interface SandboxStore {

    List<Sandbox> list();

    List<Sandbox> listByWorker(String workerId);

    Optional<Sandbox> find(String id);

    /** The sandbox of this kind for this owner (an employee id or a project id). */
    Optional<Sandbox> findFor(String kind, String ownerId);

    void save(Sandbox sandbox);

    void delete(String id);
}
