package com.fkl.sdk.model;

/**
 * One selectable version of a game: the default format ({@code format: ""}) or a generated variant
 * ({@code format} equals {@code game_variant.format}, e.g. {@code chd}, {@code iso}, {@code zip}).
 */
public record GameVersion(
        String format,
        String label,
        String fileName,
        Long sizeBytes,
        Boolean isDefault,
        Boolean exists) {
}
