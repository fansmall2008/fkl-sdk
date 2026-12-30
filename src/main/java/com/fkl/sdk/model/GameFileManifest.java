package com.fkl.sdk.model;

import java.util.List;

/** Run file manifest returned by {@code GET /games/{gameId}/files}. */
public record GameFileManifest(
        Long gameId,
        String version,
        String versionLabel,
        Boolean multiFile,
        List<GameFileEntry> files) {
}
