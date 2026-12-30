package com.fkl.sdk;

import com.fkl.sdk.TestServer.MockResponse;
import com.fkl.sdk.exception.FkApiException;
import com.fkl.sdk.model.CachedMedia;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaCacheTest {

    private static TestServer server;

    @TempDir
    Path tempDir;

    private MediaCache cache;

    @BeforeAll
    static void startServer() throws IOException {
        server = new TestServer();
    }

    @BeforeEach
    void reset() {
        server.requests().clear();
        server.handler(null);
        cache = new MediaCache(tempDir.resolve("cache"));
    }

    private static FkClient client() {
        return FkClient.builder()
                .baseUrl(server.url())
                .token("fka_test")
                .retryPolicy(RetryPolicy.none())
                .build();
    }

    @Test
    void platformIconIsCachedAndRevalidated() throws IOException {
        byte[] png = {1, 2, 3, 4};
        server.handler(request -> {
            if ("\"e1\"".equals(request.header("If-None-Match"))) {
                return MockResponse.bytes(304, Map.of("ETag", "\"e1\""), new byte[0]);
            }
            return MockResponse.bytes(200, Map.of("Content-Type", "image/png", "ETag", "\"e1\""), png);
        });

        CachedMedia first = cache.platformIcon(client(), 3);
        assertFalse(first.notModified());
        assertEquals("image/png", first.contentType());
        assertEquals("\"e1\"", first.etag());
        assertArrayEquals(png, first.readBytes());
        assertNull(server.requests().get(0).header("If-None-Match"));
        assertEquals("/api/agent/v1/platforms/3/icon", server.requests().get(0).path());
        assertTrue(Files.exists(tempDir.resolve("cache/icons/platform-3.bin")));

        CachedMedia second = cache.platformIcon(client(), 3);
        assertTrue(second.notModified());
        assertEquals("image/png", second.contentType());
        assertEquals("\"e1\"", second.etag());
        assertArrayEquals(png, second.readBytes());
        assertEquals("\"e1\"", server.lastRequest().header("If-None-Match"));
        assertEquals(2, server.requests().size());
    }

    @Test
    void newEtagReplacesCachedContent() throws IOException {
        byte[] oldBytes = {1, 2};
        byte[] newBytes = {9, 9, 9};
        server.handler(request -> {
            if ("\"e1\"".equals(request.header("If-None-Match"))) {
                return MockResponse.bytes(200,
                        Map.of("Content-Type", "image/png", "ETag", "\"e2\""), newBytes);
            }
            return MockResponse.bytes(200, Map.of("Content-Type", "image/png", "ETag", "\"e1\""), oldBytes);
        });

        CachedMedia first = cache.platformIcon(client(), 7);
        assertEquals("\"e1\"", first.etag());
        assertArrayEquals(oldBytes, first.readBytes());

        CachedMedia second = cache.platformIcon(client(), 7);
        assertFalse(second.notModified());
        assertEquals("\"e2\"", second.etag());
        assertArrayEquals(newBytes, second.readBytes());
        assertArrayEquals(newBytes,
                Files.readAllBytes(tempDir.resolve("cache/icons/platform-7.bin")));
    }

    @Test
    void gameMediaIsStoredUnderGameDirectory() throws IOException {
        byte[] jpeg = {5, 6, 7};
        server.handler(request -> MockResponse.bytes(200,
                Map.of("Content-Type", "image/jpeg", "ETag", "\"m1\""), jpeg));

        CachedMedia media = cache.gameMedia(client(), 101, "box2d");

        assertFalse(media.notModified());
        assertEquals("image/jpeg", media.contentType());
        assertEquals("\"m1\"", media.etag());
        assertArrayEquals(jpeg, media.readBytes());
        assertEquals("/api/agent/v1/media/101/box2d", server.lastRequest().path());
        assertTrue(Files.exists(tempDir.resolve("cache/media/101/box2d.bin")));
    }

    @Test
    void notFoundPropagatesApiException() {
        server.handler(request -> MockResponse.json(404,
                "{\"success\":false,\"code\":\"MEDIA_NOT_FOUND\",\"message\":\"no media\"}"));

        FkApiException error = assertThrows(FkApiException.class,
                () -> cache.gameMedia(client(), 101, "wheel"));

        assertEquals(404, error.httpStatus());
        assertEquals("MEDIA_NOT_FOUND", error.code());
    }
}
