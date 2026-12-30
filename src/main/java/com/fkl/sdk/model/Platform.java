package com.fkl.sdk.model;

/** A platform entry of {@code GET /platforms}. */
public record Platform(
        Long id,
        String name,
        String system,
        Integer systemId,
        String systemKey,
        Long gameCount,
        String iconUrl) {
}
