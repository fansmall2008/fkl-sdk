package com.fkl.sdk.model;

/**
 * One file entry of a game manifest. {@code fileId} is opaque: pass it back to the SDK as-is.
 * {@code role} is {@code main} (main file of the selected version) or {@code disc} (extra discs of a multi-file game).
 */
public record GameFileEntry(
        String fileId,
        String role,
        String fileName,
        String relativePath,
        Long sizeBytes,
        Long modifiedAt,
        String md5,
        String crc32) {
}
