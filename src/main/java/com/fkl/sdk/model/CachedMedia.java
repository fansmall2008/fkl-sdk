package com.fkl.sdk.model;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A media/icon file managed by {@code MediaCache}.
 *
 * @param file         local cache file
 * @param contentType  content type reported by the server (or remembered from the earlier fetch)
 * @param etag         ETag of the cached content
 * @param notModified  {@code true} when the server confirmed the cached copy is still current (HTTP 304)
 */
public record CachedMedia(Path file, String contentType, String etag, boolean notModified) {

    /** Reads the cached file content. */
    public byte[] readBytes() throws IOException {
        return Files.readAllBytes(file);
    }
}
