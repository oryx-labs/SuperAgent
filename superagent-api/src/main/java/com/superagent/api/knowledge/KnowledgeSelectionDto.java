package com.superagent.api.knowledge;

import java.util.List;

/** Which knowledge bases an Agent / project searches; empty bases = every enabled base. */
public record KnowledgeSelectionDto(String scopeType, String scopeId, List<String> bases) {
}
