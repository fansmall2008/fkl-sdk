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

    /** Whether the server advertises the given capability (e.g. {@code "control"}). */
    public boolean hasCapability(String capability) {
        return capabilities != null && capabilities.contains(capability);
    }
}
