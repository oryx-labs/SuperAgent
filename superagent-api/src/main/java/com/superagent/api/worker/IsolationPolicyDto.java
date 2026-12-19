package com.superagent.api.worker;

/**
 * The isolation policy: the platform's default expected level for Workers ({@code defaultLevel}, null: none set) and
 * the current company's minimum ({@code companyMin}, null: no minimum). Changing the default is the operator's; the
 * minimum is the company's own.
 */
public record IsolationPolicyDto(String defaultLevel, String companyMin) {
}
