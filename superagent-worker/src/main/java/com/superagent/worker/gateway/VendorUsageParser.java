package com.superagent.worker.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Optional;

/**
 * Extracts billed token counts from vendor JSON fragments (#34), split the way {@code TokenUsage} keeps them:
 * uncached input, cache read, cache write and output.
 */
final class VendorUsageParser {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Partial or complete usage from one JSON object; fields may arrive across SSE events. */
    record Snippet(long input, long cacheRead, long cacheWrite, long output, boolean hasInput, boolean hasOutput) {
        long total() {
            return Math.max(0, input) + Math.max(0, cacheRead) + Math.max(0, cacheWrite) + Math.max(0, output);
        }
    }

    private VendorUsageParser() {
    }

    static Optional<Snippet> parse(String json) {
        if (json == null || json.isBlank() || json.regionMatches(true, 0, "[DONE]", 0, 6)) {
            return Optional.empty();
        }
        try {
            return parse(JSON.readTree(json));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    static Optional<Snippet> parse(JsonNode root) {
        if (root == null || root.isMissingNode() || root.isNull()) {
            return Optional.empty();
        }
        JsonNode usage = root.path("usage");
        if (!usage.isObject()) {
            usage = root.path("message").path("usage");
        }
        if (!usage.isObject()) {
            // OpenAI Responses: usage sits under response.usage on response.completed (R07).
            usage = root.path("response").path("usage");
        }
        if (!usage.isObject()) {
            return Optional.empty();
        }
        // OpenAI / DeepSeek chat.completions — prompt already includes cache.
        if (usage.has("prompt_tokens") || usage.has("completion_tokens")) {
            long prompt = Math.max(0, usage.path("prompt_tokens").asLong(0));
            long completion = Math.max(0, usage.path("completion_tokens").asLong(0));
            long cached = Math.min(prompt, Math.max(0, usage.path("prompt_tokens_details").path("cached_tokens").asLong(0)));
            boolean hasIn = usage.has("prompt_tokens");
            boolean hasOut = usage.has("completion_tokens");
            if (!hasIn && !hasOut) {
                return Optional.empty();
            }
            return Optional.of(new Snippet(hasIn ? prompt - cached : 0, cached, 0, hasOut ? completion : 0, hasIn, hasOut));
        }
        // Anthropic Messages / OpenAI Responses-style input_tokens + output_tokens
        if (usage.has("input_tokens") || usage.has("output_tokens")
                || usage.has("cache_read_input_tokens") || usage.has("cache_creation_input_tokens")) {
            long input = Math.max(0, usage.path("input_tokens").asLong(0));
            long cacheRead = Math.max(0, usage.path("cache_read_input_tokens").asLong(0));
            long cacheWrite = Math.max(0, usage.path("cache_creation_input_tokens").asLong(0));
            long cachedDetail = Math.max(0, usage.path("input_tokens_details").path("cached_tokens").asLong(0));
            long output = Math.max(0, usage.path("output_tokens").asLong(0));
            boolean hasIn = usage.has("input_tokens") || usage.has("cache_read_input_tokens")
                    || usage.has("cache_creation_input_tokens") || usage.path("input_tokens_details").isObject();
            boolean hasOut = usage.has("output_tokens");
            long uncached;
            if (usage.path("input_tokens_details").isObject() && usage.has("input_tokens")) {
                // Responses: input_tokens includes cache; split it out like TokenUsage keeps them.
                long cached = Math.min(input, cachedDetail);
                uncached = input - cached;
                cacheRead = cached;
                cacheWrite = 0;
            } else {
                uncached = input; // Anthropic: input_tokens is uncached input already
            }
            return Optional.of(new Snippet(uncached, cacheRead, cacheWrite, hasOut ? output : 0, hasIn, hasOut));
        }
        return Optional.empty();
    }
}
