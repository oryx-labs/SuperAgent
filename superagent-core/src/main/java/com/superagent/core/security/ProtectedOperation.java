package com.superagent.core.security;

import java.time.Instant;

/**
 * One external operation with a side effect (creating a pull request, merging, pushing, sending a message, writing a
 * document), recorded before it runs (docs/superagent-agent-security.html §5.4): who asked for it, which credential
 * identity carries it out, what it touches, the normalized parameters (never a token), the content version
 * (commit SHA, document version), its approval state and the external result. {@code operationKey} is stable per
 * task and operation so a retry reuses the same row.
 *
 * <p>States: {@link #PENDING_APPROVAL} → {@link #APPROVED} → {@link #EXECUTING} → {@link #SUCCEEDED} /
 * {@link #FAILED} / {@link #UNKNOWN}. Claiming the right to execute is a conditional update, so only one caller
 * moves a row to EXECUTING; one that timed out becomes UNKNOWN, to be reconciled before anything is sent again.
 */
public record ProtectedOperation(String id, String operationKey, String taskId, String step, String userId,
                                 String credential, String tool, String target, String paramsJson,
                                 String contentVersion, String status, String approval, String externalId,
                                 String result, Instant createdAt, Instant updatedAt) {

    public static final String PENDING_APPROVAL = "PENDING_APPROVAL";
    public static final String APPROVED = "APPROVED";
    public static final String EXECUTING = "EXECUTING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String FAILED = "FAILED";
    public static final String UNKNOWN = "UNKNOWN";

    public ProtectedOperation {
        paramsJson = paramsJson == null ? null : paramsJson.length() > 8192 ? paramsJson.substring(0, 8192) : paramsJson;
        result = result == null ? null : result.length() > 1000 ? result.substring(0, 1000) : result;
    }

    public boolean terminal() {
        return SUCCEEDED.equals(status) || FAILED.equals(status) || UNKNOWN.equals(status);
    }
}
