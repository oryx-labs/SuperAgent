package com.superagent.core.org;

import java.util.List;

/** The log of directory sync runs, within the current company. */
public interface OrgSyncRunStore {

    void save(OrgSyncRun run);

    /** Newest first. */
    List<OrgSyncRun> recent(int limit);
}
