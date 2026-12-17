package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;

/** The company every store query is scoped to. */
final class TenantSchema {

    private TenantSchema() {
    }

    /** The company the current query is for; fails when there is none (see {@link TenantContext#require()}). */
    static String company() {
        return TenantContext.require();
    }
}
