package com.superagent.core.usage;

import com.superagent.core.gateway.GatewayReportMode;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Which usage rows a report reads, shared by the in-memory and SQL reads so both count the same rows. */
public final class UsageRows {

    private UsageRows() {
    }

    /**
     * {@code GATEWAY_PRIMARY}: a run the gateway settled is reported from its gateway row, and the CLI's row for that
     * run is dropped (one or the other, never both); runs with no gateway settlement keep the CLI's row.
     * {@code LEGACY} / {@code SHADOW}: only the CLI's (and other non-gateway) rows; gateway rows stay in the store
     * for reconciliation.
     */
    public static List<UsageRecord> reportRows(GatewayReportMode mode, List<UsageRecord> rows) {
        if (mode != GatewayReportMode.GATEWAY_PRIMARY) {
            return rows.stream().filter(r -> !UsageContext.SOURCE_GATEWAY.equals(r.source())).toList();
        }
        Set<String> settled = new HashSet<>();
        for (UsageRecord r : rows) {
            if (UsageContext.SOURCE_GATEWAY.equals(r.source()) && r.runId() != null && !r.runId().isBlank()) {
                settled.add(r.runId());
            }
        }
        return rows.stream().filter(r -> {
            boolean gateway = UsageContext.SOURCE_GATEWAY.equals(r.source());
            boolean paired = r.runId() != null && settled.contains(r.runId());
            return gateway ? paired : !paired;
        }).toList();
    }
}
