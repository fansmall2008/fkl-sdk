package com.fkl.sdk.model;

/** Library counts advertised by {@code GET /meta}. */
public record LibraryCounts(Long platforms, Long games, Long variants) {
}
