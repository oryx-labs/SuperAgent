package com.superagent.api.org;

/** The office suite the company's organisation follows ({@code provider} null = none, kept by hand). */
public record OrgSuiteDto(String provider, boolean autoSync) {

    /** {@code provider}: feishu, dingtalk, wecom, or blank for none; {@code autoSync} null keeps the current value. */
    public record Save(String provider, Boolean autoSync) {
    }
}
