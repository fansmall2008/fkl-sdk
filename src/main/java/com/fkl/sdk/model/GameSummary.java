package com.fkl.sdk.model;

/** One game entry of {@code GET /games}. */
public record GameSummary(
        Long id,
        String name,
        Long platformId,
        String platformName,
        String systemKey,
        String fileName,
        Boolean fileExists,
        String coverUrl) {
}
