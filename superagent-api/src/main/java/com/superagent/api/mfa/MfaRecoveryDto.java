package com.superagent.api.mfa;

import java.util.List;

/** One-time recovery codes, shown once when two-step verification is turned on. */
public record MfaRecoveryDto(List<String> recoveryCodes) {
}
