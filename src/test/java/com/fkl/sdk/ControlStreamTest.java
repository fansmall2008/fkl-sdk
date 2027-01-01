package com.fkl.sdk;

import com.fkl.sdk.exception.FkApiException;
import com.fkl.sdk.exception.FkSdkException;
import com.fkl.sdk.exception.FkTransportException;
import com.fkl.sdk.model.ControlCommand;
import com.fkl.sdk.model.ControlConnected;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ControlStreamTest {

    private static final String PAYLOAD =
            ": ping\n\n"
                    + "event: connected\n"
                    + "data: {\"serverTime\":1795681800000,\"protocol\":\"v1\"}\n\n"
                    + "event: command\n"
                    + "data: {\"id\":\"cmd_1\",\"type\":\"launch\",\"gameId\":101,\"gameName\":\"穿越时空\","
                    + "\"platformId\":3,\"systemKey\":\"psx\",\"version\":\"\",\"issuedAt\":1795681800000,"
                    + "\"expiresAt\":1795681830000,\"unknownField\":42}\n\n"
                    + ": ping\n\n"
                    + "event: command\n"
                    + "data: {\"id\":\"cmd_2\",\"type\":\"futureType\",\"gameId\":102}\n\n"
                    + "event: somethingElse\n"
                    + "data: {\"ignored\":true}\n\n";

    @Test
    void receivesConnectedAndCommandsInOrder() throws Exception {
        try (SseMock mock = new SseMock(PAYLOAD, false);
             ControlStream stream = clientFor(mock).openControlStream()) {

            assertEquals("text/event-stream", mock.acceptHeader);
            assertEquals("Bearer fka_test", mock.authHeader);

            ControlConnected connected = stream.awaitConnected(Duration.ofSeconds(5));
            assertNotNull(connected);
            assertEquals("v1", connected.protocol());
            assertEquals(1795681800000L, connected.serverTime());

            ControlCommand first = stream.nextCommand(Duration.ofSeconds(5));
            assertNotNull(first);
            assertEquals("cmd_1", first.id());
            assertEquals("launch", first.type());
            assertTrue(first.isLaunch());
            assertEquals(101L, first.gameId());
            assertEquals("穿越时空", first.gameName());
            assertEquals(3L, first.platformId());
            assertEquals("psx", first.systemKey());
            assertEquals("", first.version());
            assertEquals(1795681800000L, first.issuedAt());
            assertEquals(1795681830000L, first.expiresAt());
            assertFalse(first.isExpiredAt(1795681820000L));
            assertTrue(first.isExpiredAt(1795681830001L));

            ControlCommand second = stream.nextCommand(Duration.ofSeconds(5));
            assertNotNull(second);
            assertEquals("cmd_2", second.id());
            assertEquals("futureType", second.type());
            assertFalse(second.isLaunch());
            assertNull(second.version());
            assertNull(second.expiresAt());
            assertFalse(second.isExpiredAt(Long.MAX_VALUE));

            // The payload ends the stream: nextCommand returns null once the EOF is observed.
            assertNull(stream.nextCommand(Duration.ofSeconds(5)));
            waitForClosed(stream);
            assertTrue(stream.isClosed());
            assertNull(stream.error());
        }
    }

    @Test
    void nextCommandReturnsNullOnTimeoutWhenIdle() throws Exception {
        try (SseMock mock = new SseMock("event: connected\ndata: {\"protocol\":\"v1\"}\n\n", true);
             ControlStream stream = clientFor(mock).openControlStream()) {

            assertNotNull(stream.awaitConnected(Duration.ofSeconds(5)));
            assertFalse(stream.isClosed());
            assertNull(stream.nextCommand(Duration.ofMillis(100)));
            assertFalse(stream.isClosed());
        }
    }

    @Test
    void awaitConnectedTimesOutWhenConnectedEventIsMissing() throws Exception {
        try (SseMock mock = new SseMock(": ping\n\n", true);
             ControlStream stream = clientFor(mock).openControlStream()) {

            assertNull(stream.awaitConnected(Duration.ofMillis(100)));
            assertFalse(stream.isClosed());
        }
    }

    @Test
    void awaitConnectedFailsWhenStreamEndsEarly() throws Exception {
        try (SseMock mock = new SseMock(": ping\n\n", false);
             ControlStream stream = clientFor(mock).openControlStream()) {

            FkTransportException error = assertThrows(FkTransportException.class,
                    () -> stream.awaitConnected(Duration.ofSeconds(5)));
            assertTrue(error.getMessage().contains("connected"));
        }
    }

    @Test
    void closeTerminatesOpenStream() throws Exception {
        try (SseMock mock = new SseMock("event: connected\ndata: {\"protocol\":\"v1\"}\n\n", true)) {
            ControlStream stream = clientFor(mock).openControlStream();
            assertNotNull(stream.awaitConnected(Duration.ofSeconds(5)));

            stream.close();

            waitForClosed(stream);
            assertTrue(stream.isClosed());
            assertNull(stream.nextCommand(Duration.ofMillis(100)));
        }
    }

    @Test
    void openMapsErrorEnvelopeToApiException() throws Exception {
        HttpServer errorServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        errorServer.createContext("/", exchange -> {
            byte[] body = "{\"success\":false,\"code\":\"SERVICE_DISABLED\",\"message\":\"service disabled\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(403, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
            exchange.close();
        });
        errorServer.start();
        try {
            FkClient client = FkClient.builder()
                    .baseUrl("http://127.0.0.1:" + errorServer.getAddress().getPort())
                    .token("fka_test")
                    .retryPolicy(RetryPolicy.none())
                    .build();

            FkApiException error = assertThrows(FkApiException.class, client::openControlStream);
            assertEquals(403, error.httpStatus());
            assertEquals("SERVICE_DISABLED", error.code());
        } finally {
            errorServer.stop(0);
        }
    }

    @Test
    void openWithoutTokenFailsBeforeConnecting() throws Exception {
        try (SseMock mock = new SseMock("", false)) {
            FkClient anonymous = FkClient.builder().baseUrl(mock.url()).retryPolicy(RetryPolicy.none()).build();
            assertThrows(FkSdkException.class, anonymous::openControlStream);
            assertNull(mock.authHeader);
        }
    }

    private static FkClient clientFor(SseMock mock) {
        return FkClient.builder()
                .baseUrl(mock.url())
                .token("fka_test")
                .retryPolicy(RetryPolicy.none())
                .build();
    }

    private static void waitForClosed(ControlStream stream) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!stream.isClosed() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
    }

    /**
     * Minimal SSE mock: writes the payload in small chunks (to exercise line reassembly across reads)
     * and optionally keeps the connection open until {@link #release} / {@link #close()} is called.
     */
    private static final class SseMock implements AutoCloseable {

        private final HttpServer server;
        private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "fkl-sdk-sse-mock");
            thread.setDaemon(true);
            return thread;
        });
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile String acceptHeader;
        private volatile String authHeader;

        SseMock(String payload, boolean keepOpen) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> handle(exchange, payload, keepOpen));
            server.setExecutor(executor);
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private void handle(HttpExchange exchange, String payload, boolean keepOpen) throws IOException {
            acceptHeader = exchange.getRequestHeaders().getFirst("Accept");
            authHeader = exchange.getRequestHeaders().getFirst("Authorization");
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=UTF-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-cache");
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            try {
                byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
                int chunk = 11;
                for (int i = 0; i < bytes.length; i += chunk) {
                    out.write(bytes, i, Math.min(chunk, bytes.length - i));
                    out.flush();
                }
                if (keepOpen) {
                    release.await(10, TimeUnit.SECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
                // client closed the connection
            } finally {
                try {
                    out.close();
                } catch (IOException ignored) {
                    // best effort
                }
                exchange.close();
            }
        }

        @Override
        public void close() {
            release.countDown();
            server.stop(0);
            executor.shutdownNow();
        }
    }
}
