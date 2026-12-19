package com.superagent.core.apikey;

/**
 * One model an API key's endpoints list (recorded when the key was added, changed or enabled): which key it came
 * from, the CLI that runs it, and the protocol endpoint that listed it ({@code openai} / {@code anthropic}).
 */
public record ApiKeyModel(String keyId, String modelId, String cli, String source) {
}
