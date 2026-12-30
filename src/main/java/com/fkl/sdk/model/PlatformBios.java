package com.fkl.sdk.model;

import java.util.List;

/** Response of {@code GET /platforms/{platformId}/bios}: BIOS requirements and availability. */
public record PlatformBios(
        Long platformId,
        String systemKey,
        Boolean hasBiosTable,
        Boolean biosRequiredSatisfied,
        List<String> missingRequired,
        List<BiosEntry> entries) {
}
