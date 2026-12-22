package com.superagent.permission;

import com.superagent.core.permission.Decision;
import com.superagent.core.permission.PermissionRequest;

/**
 * Where every permission decision is recorded (docs/superagent-permission.html §7.3): who, what on which resource,
 * allowed or denied, the source and rule / reason, how long it took, whether it came from the external allow cache,
 * and the context. Implemented over the platform's audit trail; tests may pass their own.
 */
public interface PermissionAudit {

    void record(String companyId, PermissionRequest request, Decision decision, long durationMs);
}
