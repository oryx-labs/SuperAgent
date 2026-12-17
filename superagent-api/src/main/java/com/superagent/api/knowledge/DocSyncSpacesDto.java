package com.superagent.api.knowledge;

import java.util.List;

/** The spaces one sync source shows the signed-in administrator, for picking what to sync. */
public record DocSyncSpacesDto(String source, String label, List<Space> spaces, String error) {

    public record Space(String id, String name) {
    }
}
