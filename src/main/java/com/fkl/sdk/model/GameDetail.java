package com.fkl.sdk.model;

import java.util.List;
import java.util.Map;

/** Game detail returned by {@code GET /games/{gameId}}. */
public record GameDetail(
        Long id,
        String gameId,
        String name,
        String translatedName,
        String desc,
        String translatedDesc,
        Long platformId,
        String platformName,
        Integer systemId,
        String systemKey,
        String developer,
        String publisher,
        String genre,
        String players,
        Double rating,
        String releaseDate,
        String fileName,
        Boolean multiFile,
        List<GameVersion> versions,
        Map<String, String> media) {
}
