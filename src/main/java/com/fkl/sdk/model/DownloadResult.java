package com.fkl.sdk.model;

import java.nio.file.Path;

/**
 * Result of a (resumable) file download.
 *
 * @param file       final local file
 * @param sizeBytes  final file size
 * @param etag       ETag reported by the server for the downloaded content, or {@code null} when skipped
 * @param skipped    {@code true} when the local file already matched {@code sizeBytes}/{@code modifiedAt}
 */
public record DownloadResult(Path file, long sizeBytes, String etag, boolean skipped) {
}
