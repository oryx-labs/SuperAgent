package com.superagent.api.settings;

import java.util.List;

/** An SMS provider available for selection. */
public record SmsProviderOptionDto(String id, String label, List<SmsFieldDto> fields) {
}
