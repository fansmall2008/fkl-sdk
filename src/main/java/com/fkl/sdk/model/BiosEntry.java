package com.fkl.sdk.model;

/**
 * One BIOS entry of {@code GET /platforms/{platformId}/bios}.
 * When {@code installed} is {@code false}, {@code sizeBytes}/{@code fileMd5}/{@code fileId} are {@code null}.
 */
public record BiosEntry(
        String file,
        String desc,
        String requirement,
        String md5,
        String region,
        String coreOnly,
        String alias,
        Boolean installed,
        String verification,
        Long sizeBytes,
        String fileMd5,
        String fileId) {
}
