package com.fkl.sdk.model;

import java.util.List;

/** Response of {@code GET /meta}: server metadata and capability negotiation. */
public record MetaResponse(
        String protocol,
        ServerInfo server,
        Boolean serviceEnabled,
        List<String> capabilities,
        String libraryRevision,
        LibraryCounts counts,
        Long serverTime) {
}
