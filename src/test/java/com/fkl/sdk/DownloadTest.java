package com.fkl.sdk;

import com.fkl.sdk.TestServer.MockResponse;
import com.fkl.sdk.exception.FkApiException;
import com.fkl.sdk.exception.FkDownloadException;
import com.fkl.sdk.model.DownloadResult;
import com.fkl.sdk.model.GameFileEntry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DownloadTest {

    private static final byte[] FULL = "0123456789".getBytes(StandardCharsets.UTF_8);
    private static final String ETAG = "\"10-1795000000000\"";
    private static final long MODIFIED = 1795000000000L;

    private static TestServer server;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void startServer() throws IOException {
        server = new TestServer();
    }

    @BeforeEach
    void resetServer() {
        server.requests().clear();
        server.handler(null);
    }

    private static FkClient client() {
        return FkClient.builder()
                .baseUrl(server.url())
                .token("fka_test")
                .retryPolicy(RetryPolicy.none())
                .build();
    }

    private static FkClient retryingClient(int maxAttempts) {
        return FkClient.builder()
                .baseUrl(server.url())
                .token("fka_test")
                .retryPolicy(RetryPolicy.builder()
                        .maxAttempts(maxAttempts)
                        .baseDelayMillis(1)
                        .maxDelayMillis(5)
                        .build())
                .build();
    }

    private static Path partOf(Path target) {
        return target.resolveSibling(target.getFileName() + ".part");
    }

    private static Path metaOf(Path target) {
        return target.resolveSibling(target.getFileName() + ".part.meta");
    }

    private static void seedPart(Path target, byte[] partial, String etag) throws IOException {
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        Files.write(partOf(target), partial);
        Files.writeString(metaOf(target), "fileId=fid-1\netag=" + etag + "\n");
    }

    private static MockResponse partialResponse(byte[] body, String etag, String contentRange) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/octet-stream");
        headers.put("ETag", etag);
        headers.put("Content-Range", contentRange);
        return MockResponse.bytes(206, headers, body);
    }

    @Test
    void downloadsFileAndSetsModifiedTime() throws IOException {
        server.handler(request -> {
            assertEquals("/api/agent/v1/files/fid-1", request.path());
            return MockResponse.bytes(200,
                    Map.of("Content-Type", "application/octet-stream", "ETag", ETAG), FULL);
        });

        Path target = tempDir.resolve("cache/Chrono Cross (USA).chd");
        DownloadResult result = client().downloadFile("fid-1", target, 10L, MODIFIED);

        assertFalse(result.skipped());
        assertEquals(10L, result.sizeBytes());
        assertEquals(ETAG, result.etag());
        assertArrayEquals(FULL, Files.readAllBytes(target));
        assertEquals(MODIFIED, Files.getLastModifiedTime(target).toMillis());
        assertFalse(Files.exists(partOf(target)));
        assertFalse(Files.exists(metaOf(target)));
        assertEquals("Bearer fka_test", server.lastRequest().header("Authorization"));
        assertNull(server.lastRequest().header("Range"));
    }

    @Test
    void skipsWhenLocalFileMatches() throws IOException {
        Path target = tempDir.resolve("a.chd");
        Files.write(target, FULL);
        Files.setLastModifiedTime(target, FileTime.fromMillis(MODIFIED));
        server.handler(request -> MockResponse.json(500,
                "{\"success\":false,\"code\":\"INTERNAL_ERROR\",\"message\":\"should not be called\"}"));

        DownloadResult result = client().downloadFile("fid-1", target, 10L, MODIFIED);

        assertTrue(result.skipped());
        assertEquals(10L, result.sizeBytes());
        assertTrue(server.requests().isEmpty());
    }

    @Test
    void resumesFromPartFileWithRangeRequest() throws IOException {
        Path target = tempDir.resolve("multi.bin");
        seedPart(target, Arrays.copyOfRange(FULL, 0, 4), ETAG);

        server.handler(request -> {
            assertEquals("bytes=4-", request.header("Range"));
            return partialResponse(Arrays.copyOfRange(FULL, 4, 10), ETAG, "bytes 4-9/10");
        });

        DownloadResult result = client().downloadFile("fid-1", target, 10L, MODIFIED);

        assertFalse(result.skipped());
        assertArrayEquals(FULL, Files.readAllBytes(target));
        assertEquals(MODIFIED, Files.getLastModifiedTime(target).toMillis());
        assertEquals(1, server.requests().size());
        assertEquals("bytes=4-", server.lastRequest().header("Range"));
    }

    @Test
    void restartsFromScratchWhenEtagChangesOnResume() throws IOException {
        Path target = tempDir.resolve("changed.bin");
        seedPart(target, Arrays.copyOfRange(FULL, 0, 4), "\"10-OLD\"");

        int[] calls = {0};
        server.handler(request -> {
            calls[0]++;
            if (calls[0] == 1) {
                assertNotNull(request.header("Range"));
                return partialResponse(Arrays.copyOfRange(FULL, 4, 10), ETAG, "bytes 4-9/10");
            }
            assertNull(request.header("Range"));
            return MockResponse.bytes(200, Map.of("ETag", ETAG), FULL);
        });

        DownloadResult result = retryingClient(3).downloadFile("fid-1", target, 10L, MODIFIED);

        assertArrayEquals(FULL, Files.readAllBytes(target));
        assertEquals(MODIFIED, Files.getLastModifiedTime(target).toMillis());
        assertEquals(2, calls[0]);
    }

    @Test
    void writesFullBodyWhenServerIgnoresRange() throws IOException {
        Path target = tempDir.resolve("ignore-range.bin");
        seedPart(target, Arrays.copyOfRange(FULL, 0, 4), ETAG);

        server.handler(request -> {
            assertNotNull(request.header("Range"));
            return MockResponse.bytes(200, Map.of("Content-Type", "application/octet-stream", "ETag", ETAG), FULL);
        });

        DownloadResult result = client().downloadFile("fid-1", target, 10L, MODIFIED);

        assertArrayEquals(FULL, Files.readAllBytes(target));
        assertEquals(1, server.requests().size());
    }

    @Test
    void sizeMismatchThrowsDownloadExceptionAndCleansUp() {
        server.handler(request -> MockResponse.bytes(200, Map.of("ETag", ETAG),
                Arrays.copyOfRange(FULL, 0, 5)));

        Path target = tempDir.resolve("short.bin");
        FkDownloadException error = assertThrows(FkDownloadException.class,
                () -> client().downloadFile("fid-1", target, 10L, MODIFIED));

        assertTrue(error.getMessage().contains("Size mismatch"));
        assertFalse(Files.exists(target));
        assertFalse(Files.exists(partOf(target)));
        assertFalse(Files.exists(metaOf(target)));
    }

    @Test
    void finalizesAlreadyCompletePartWithoutRequest() throws IOException {
        Path target = tempDir.resolve("done.bin");
        seedPart(target, FULL, ETAG);
        server.handler(request -> MockResponse.json(500,
                "{\"success\":false,\"code\":\"INTERNAL_ERROR\",\"message\":\"should not be called\"}"));

        DownloadResult result = client().downloadFile("fid-1", target, 10L, MODIFIED);

        assertFalse(result.skipped());
        assertArrayEquals(FULL, Files.readAllBytes(target));
        assertEquals(MODIFIED, Files.getLastModifiedTime(target).toMillis());
        assertTrue(server.requests().isEmpty());
    }

    @Test
    void unsatisfiedRange416WithCompletePartFinalizes() throws IOException {
        Path target = tempDir.resolve("range416.bin");
        seedPart(target, FULL, ETAG);

        server.handler(request -> {
            assertEquals("bytes=10-", request.header("Range"));
            return MockResponse.bytes(416, Map.of("Content-Range", "bytes */10"), new byte[0]);
        });

        DownloadResult result = client().downloadFile("fid-1", target, null, null);

        assertFalse(result.skipped());
        assertArrayEquals(FULL, Files.readAllBytes(target));
        assertEquals(1, server.requests().size());
    }

    @Test
    void retriesAfterServerErrorThenSucceeds() throws IOException {
        Deque<MockResponse> responses = new ArrayDeque<>();
        responses.add(MockResponse.json(500,
                "{\"success\":false,\"code\":\"INTERNAL_ERROR\",\"message\":\"boom\"}"));
        responses.add(MockResponse.bytes(200, Map.of("ETag", ETAG), FULL));
        server.handler(request -> responses.poll());

        Path target = tempDir.resolve("retry.bin");
        DownloadResult result = retryingClient(2).downloadFile("fid-1", target, 10L, MODIFIED);

        assertArrayEquals(FULL, Files.readAllBytes(target));
        assertEquals(2, server.requests().size());
    }

    @Test
    void errorEnvelopeMapsToFkApiException() {
        server.handler(request -> MockResponse.json(404,
                "{\"success\":false,\"code\":\"FILE_NOT_FOUND\",\"message\":\"file missing\"}"));

        Path target = tempDir.resolve("missing.bin");
        FkApiException error = assertThrows(FkApiException.class,
                () -> client().downloadFile("fid-x", target, null, null));

        assertEquals(404, error.httpStatus());
        assertEquals("FILE_NOT_FOUND", error.code());
        assertFalse(Files.exists(target));
    }

    @Test
    void manifestEntryOverloadUsesMetadataAndSkipsSecondTime() throws IOException {
        GameFileEntry entry = new GameFileEntry("fid-1", "main", "name.chd", "name.chd", 10L, MODIFIED, null, null);
        server.handler(request -> MockResponse.bytes(200, Map.of("ETag", ETAG), FULL));

        Path target = tempDir.resolve("entry.chd");
        DownloadResult first = client().downloadFile(entry, target);
        assertFalse(first.skipped());
        assertArrayEquals(FULL, Files.readAllBytes(target));
        assertEquals(MODIFIED, Files.getLastModifiedTime(target).toMillis());

        DownloadResult second = client().downloadFile(entry, target);
        assertTrue(second.skipped());
        assertEquals(1, server.requests().size());
    }
}
