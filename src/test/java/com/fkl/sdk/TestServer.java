package com.fkl.sdk;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

/** Minimal HTTP mock server for SDK tests, backed by the JDK built-in HttpServer. */
final class TestServer implements AutoCloseable {

    record RecordedRequest(String method, String path, String query, Map<String, List<String>> headers, byte[] body) {
        String header(String name) {
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isEmpty()) {
                    return entry.getValue().get(0);
                }
            }
            return null;
        }

        String bodyText() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    record MockResponse(int status, Map<String, String> headers, byte[] body) {

        static MockResponse json(int status, String json) {
            return json(status, json, Map.of());
        }

        static MockResponse json(int status, String json, Map<String, String> extraHeaders) {
            Map<String, String> headers = new LinkedHashMap<>(extraHeaders);
            headers.put("Content-Type", "application/json");
            return new MockResponse(status, headers, json.getBytes(StandardCharsets.UTF_8));
        }

        static MockResponse bytes(int status, Map<String, String> headers, byte[] body) {
            return new MockResponse(status, headers, body);
        }
    }

    private final HttpServer server;
    private final ExecutorService executor;
    private final List<RecordedRequest> requests = Collections.synchronizedList(new ArrayList<>());
    private volatile Function<RecordedRequest, MockResponse> handler;

    TestServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "fkl-sdk-test-server");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(executor);
        server.start();
    }

    void handler(Function<RecordedRequest, MockResponse> handler) {
        this.handler = handler;
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    List<RecordedRequest> requests() {
        return requests;
    }

    RecordedRequest lastRequest() {
        return requests.get(requests.size() - 1);
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] requestBody;
        try (InputStream in = exchange.getRequestBody()) {
            requestBody = in.readAllBytes();
        }
        RecordedRequest recorded = new RecordedRequest(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getRawQuery(),
                new LinkedHashMap<>(exchange.getRequestHeaders()),
                requestBody);
        requests.add(recorded);

        MockResponse response;
        try {
            Function<RecordedRequest, MockResponse> current = handler;
            response = current == null ? null : current.apply(recorded);
        } catch (RuntimeException e) {
            response = MockResponse.json(500,
                    "{\"success\":false,\"code\":\"INTERNAL_ERROR\",\"message\":\"mock handler failure\"}");
        }
        if (response == null) {
            response = MockResponse.json(404,
                    "{\"success\":false,\"code\":\"NOT_FOUND\",\"message\":\"not found\"}");
        }

        Headers outHeaders = exchange.getResponseHeaders();
        if (response.headers() != null) {
            for (Map.Entry<String, String> entry : response.headers().entrySet()) {
                outHeaders.set(entry.getKey(), entry.getValue());
            }
        }
        byte[] body = response.body() == null ? new byte[0] : response.body();
        if ("HEAD".equals(recorded.method()) || body.length == 0) {
            exchange.sendResponseHeaders(response.status(), -1);
            exchange.close();
            return;
        }
        exchange.sendResponseHeaders(response.status(), body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
