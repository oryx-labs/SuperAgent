package com.superagent.api.memory;

import java.util.List;

/**
 * A fact several agents or projects learned on their own and the company hasn't adopted yet — a hint for the
 * administrator to make it company policy, with where it was seen.
 */
public record CompanyInsightDto(String text, String category, List<Source> sources) {

    public record Source(String kind, String id, String name) {
    }
}
