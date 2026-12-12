package com.superagent.core.channel;

import java.util.Optional;

/** Which employees authorized sending as themselves on which channel. */
public interface EmployeeChannelIdentityStore {

    Optional<EmployeeChannelIdentity> find(String owner, String channel);

    void save(EmployeeChannelIdentity identity);

    void delete(String owner, String channel);
}
