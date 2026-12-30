package com.fkl.sdk;

import com.fkl.sdk.exception.FkSdkException;
import com.fkl.sdk.exception.FkTransportException;
import com.fkl.sdk.model.BinaryResponse;
import com.fkl.sdk.model.CachedMedia;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.Properties;

/**
 * Local disk cache for platform icons and game media built on conditional requests.
 * <p>
 * Layout: {@code <cacheDir>/icons/platform-<id>.bin} and {@code <cacheDir>/media/<gameId>/<mediaType>.bin},
 * each with a {@code .meta} sidecar storing the {@code ETag} and {@code Content-Type}. On every call the
 * cached {@code ETag} is sent as {@code If-None-Match}; a {@code 304} response reuses the cached file
 * ({@link CachedMedia#notModified()} is {@code true}) while a {@code 200} response replaces it.
 */
public final class MediaCache {

    private final Path cacheDir;

    public MediaCache(Path cacheDir) {
        this.cacheDir = Objects.requireNonNull(cacheDir, "cacheDir").toAbsolutePath();
    }

    public Path cacheDir() {
        return cacheDir;
    }

    /** Fetches (or revalidates) the icon of the given platform. */
    public CachedMedia platformIcon(FkClient client, long platformId) {
        Objects.requireNonNull(client, "client");
        Path file = cacheDir.resolve("icons").resolve("platform-" + platformId + ".bin");
        return fetch(file, ifNoneMatch -> client.getPlatformIcon(platformId, ifNoneMatch));
    }

    /** Fetches (or revalidates) the given media type of a game (e.g. {@code box2d}, {@code wheel}, {@code ss}). */
    public CachedMedia gameMedia(FkClient client, long gameId, String mediaType) {
        Objects.requireNonNull(client, "client");
        if (mediaType == null || mediaType.isBlank()) {
            throw new IllegalArgumentException("mediaType is required");
        }
        Path file = cacheDir.resolve("media").resolve(Long.toString(gameId)).resolve(mediaType + ".bin");
        return fetch(file, ifNoneMatch -> client.getMedia(gameId, mediaType, ifNoneMatch));
    }

    @FunctionalInterface
    private interface Fetcher {
        BinaryResponse fetch(String ifNoneMatch);
    }

    private CachedMedia fetch(Path dataFile, Fetcher fetcher) {
        Path metaFile = dataFile.resolveSibling(dataFile.getFileName() + ".meta");
        try {
            Files.createDirectories(dataFile.getParent());
            CacheMeta meta = Files.isRegularFile(dataFile) ? readMeta(metaFile) : null;
            String ifNoneMatch = meta == null ? null : meta.etag();

            BinaryResponse response = fetcher.fetch(ifNoneMatch);
            if (response.notModified()) {
                if (meta != null) {
                    return new CachedMedia(dataFile, meta.contentType(), meta.etag(), true);
                }
                // No cached copy to fall back on: force a full fetch.
                response = fetcher.fetch(null);
            }
            if (response.status() != 200 || response.body() == null) {
                throw new FkSdkException("Unexpected response status for media fetch: " + response.status());
            }
            writeFile(dataFile, response.body());
            String contentType = response.contentType() != null
                    ? response.contentType()
                    : (meta == null ? null : meta.contentType());
            writeMeta(metaFile, response.etag(), contentType);
            return new CachedMedia(dataFile, contentType, response.etag(), false);
        } catch (IOException e) {
            throw new FkTransportException("Failed to update media cache: " + dataFile, e);
        }
    }

    private record CacheMeta(String etag, String contentType) {
    }

    private static CacheMeta readMeta(Path metaFile) {
        if (!Files.isRegularFile(metaFile)) {
            return null;
        }
        try {
            Properties props = new Properties();
            try (InputStream in = Files.newInputStream(metaFile)) {
                props.load(in);
            }
            return new CacheMeta(props.getProperty("etag"), props.getProperty("contentType"));
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeMeta(Path metaFile, String etag, String contentType) throws IOException {
        Properties props = new Properties();
        if (etag != null) {
            props.setProperty("etag", etag);
        }
        if (contentType != null) {
            props.setProperty("contentType", contentType);
        }
        Path tmp = metaFile.resolveSibling(metaFile.getFileName() + ".tmp");
        try (OutputStream out = Files.newOutputStream(tmp,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            props.store(out, null);
        }
        Files.move(tmp, metaFile, StandardCopyOption.REPLACE_EXISTING);
    }

    private static void writeFile(Path dataFile, byte[] body) throws IOException {
        Path tmp = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
        Files.write(tmp, body);
        Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING);
    }
}
