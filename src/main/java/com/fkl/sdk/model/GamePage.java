package com.fkl.sdk.model;

import java.util.List;

/** A page of games returned by {@code GET /games}. */
public record GamePage(
        Integer page,
        Integer pageSize,
        Long total,
        Integer totalPages,
        List<GameSummary> games) {
}
