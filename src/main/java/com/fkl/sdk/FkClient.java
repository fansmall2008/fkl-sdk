package com.fkl.sdk;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fkl.sdk.exception.FkApiException;
import com.fkl.sdk.exception.FkDownloadException;
import com.fkl.sdk.exception.FkSdkException;
import com.fkl.sdk.exception.FkTransportException;
import com.fkl.sdk.model.BinaryResponse;
import com.fkl.sdk.model.CommandResult;
import com.fkl.sdk.model.CommandResultResponse;
import com.fkl.sdk.model.DownloadResult;
import com.fkl.sdk.model.GameDetail;
import com.fkl.sdk.model.GameFileEntry;
import com.fkl.sdk.model.GameFileManifest;
import com.fkl.sdk.model.GamePage;
import com.fkl.sdk.model.HeartbeatRequest;
import com.fkl.sdk.model.HeartbeatResponse;
import com.fkl.sdk.model.MetaResponse;
import com.fkl.sdk.model.Platform;
import com.fkl.sdk.model.PlatformBios;
import com.fkl.sdk.model.RegisterRequest;
import com.fkl.sdk.model.RegisterResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;

/**
 * Client for the Frontend-Killer Agent API v1 (see {@code docs/agent-api-v1.md}).
 * <p>
 * The client is immutable and thread-safe. It implements the SDK responsibilities of the contract:
 * bearer token injection, envelope/error mapping, 429/5xx backoff retries, resumable Range downloads
 * ({@code .part} temp file + {@code sizeBytes}/{@code modifiedAt} verification) and conditional
 * ({@code If-None-Match}) media/icon requests. Media caching on disk lives in {@link MediaCache}.
 */
public final class FkClient {

    /** Path prefix of the Agent API v1, appended to the host base URL when missing. */
    public static final String API_PREFIX = "/api/agent/v1";

    private final String baseUrl;
    private final String token;
    private final HttpClient httpClient;
    private final Duration requestTimeout;
    private final RetryPolicy retryPolicy;
    private final ObjectMapper mapper;

    private FkClient(Builder builder) {
        this.baseUrl = normalizeBaseUrl(builder.baseUrl);
        this.token = builder.token;
        this.requestTimeout = builder.requestTimeout;
        this.retryPolicy = builder.retryPolicy;
        this.httpClient = builder.httpClient != null
                ? builder.httpClient
                : HttpClient.newBuilder()
                        .connectTimeout(builder.connectTimeout)
                        .followRedirects(HttpClient.Redirect.NORMAL)
                        .build();
        this.mapper = JsonMapper.builder()
                .serializationInclusion(JsonInclude.Include.NON_NULL)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Normalized base URL, always ending with {@code /api/agent/v1}. */
    public String baseUrl() {
        return baseUrl;
    }

    /** Whether a bearer token is configured on this client. */
    public boolean hasToken() {
        return token != null && !token.isBlank();
    }

    /** Returns a new client sharing all settings but using the given bearer token. */
    public FkClient withToken(String newToken) {
        return new Builder()
                .baseUrl(baseUrl)
                .token(newToken)
                .httpClient(httpClient)
                .requestTimeout(requestTimeout)
                .retryPolicy(retryPolicy)
                .build();
    }

    // ------------------------------------------------------------------ API methods

    /**
     * {@code POST /register} — the only anonymous endpoint. Not retried: registration is not idempotent.
     */
    public RegisterResponse register(RegisterRequest request) {
        Objects.requireNonNull(request, "request");
        if (request.pairCode() == null || request.pairCode().isBlank()) {
            throw new IllegalArgumentException("pairCode is required");
        }
        JsonNode root = callForJson("POST", "/register", null, request, false, false);
        return convert(root, RegisterResponse.class);
    }

    /** {@code GET /meta} — server metadata and capability negotiation. */
    public MetaResponse meta() {
        return convert(callForJson("GET", "/meta", null, null, true, true), MetaResponse.class);
    }

    /** {@code POST /heartbeat} with an empty body. */
    public HeartbeatResponse heartbeat() {
        return heartbeat((String) null);
    }

    /** {@code POST /heartbeat} optionally reporting the agent version. */
    public HeartbeatResponse heartbeat(String agentVersion) {
        return heartbeat(HeartbeatRequest.builder().agentVersion(agentVersion).build());
    }

    /**
     * {@code POST /heartbeat} reporting the agent version, runnable systems and the running game.
     * Omitted fields are not sent so FK keeps the previously reported values.
     */
    public HeartbeatResponse heartbeat(HeartbeatRequest request) {
        Objects.requireNonNull(request, "request");
        ObjectNode body = mapper.createObjectNode();
        if (request.agentVersion() != null && !request.agentVersion().isBlank()) {
            body.put("agentVersion", request.agentVersion());
        }
        if (request.playableSystems() != null) {
            ArrayNode systems = body.putArray("playableSystems");
            for (String systemKey : request.playableSystems()) {
                systems.add(systemKey);
            }
        }
        if (request.hasRunningGameId()) {
            if (request.runningGameId() == null) {
                body.putNull("runningGameId");
            } else {
                body.put("runningGameId", request.runningGameId());
            }
        }
        Object payload = body.isEmpty() ? null : body;
        return convert(callForJson("POST", "/heartbeat", null, payload, true, true), HeartbeatResponse.class);
    }

    /** {@code GET /platforms} — platforms that have at least one game. */
    public List<Platform> platforms() {
        JsonNode root = callForJson("GET", "/platforms", null, null, true, true);
        return convertList(root, "platforms", new TypeReference<List<Platform>>() {
        });
    }

    /** {@code GET /platforms/{platformId}/bios} — BIOS requirements and availability. */
    public PlatformBios platformBios(long platformId) {
        return convert(callForJson("GET", "/platforms/" + platformId + "/bios", null, null, true, true),
                PlatformBios.class);
    }

    /** {@code GET /games} — paged game list. All filter parameters are optional (server defaults apply). */
    public GamePage games(Long platformId, String search, Integer page, Integer pageSize) {
        Map<String, String> query = new LinkedHashMap<>();
        if (platformId != null) {
            query.put("platformId", String.valueOf(platformId));
        }
        if (search != null && !search.isEmpty()) {
            query.put("search", search);
        }
        if (page != null) {
            query.put("page", String.valueOf(page));
        }
        if (pageSize != null) {
            query.put("pageSize", String.valueOf(pageSize));
        }
        return convert(callForJson("GET", "/games", query, null, true, true), GamePage.class);
    }

    /** {@code GET /games/{gameId}} — game detail including versions and available media. */
    public GameDetail game(long gameId) {
        JsonNode root = callForJson("GET", "/games/" + gameId, null, null, true, true);
        JsonNode game = root.path("game");
        if (!game.isObject()) {
            throw new FkTransportException("Malformed response: missing 'game' object");
        }
        return convert(game, GameDetail.class);
    }

    /**
     * {@code GET /games/{gameId}/files} — run file manifest of the given version
     * ({@code null} / {@code ""} / {@code default} / {@code original} select the default format;
     * anything else is a {@code game_variant.format} value such as {@code chd}).
     */
    public GameFileManifest gameFiles(long gameId, String version) {
        Map<String, String> query = new LinkedHashMap<>();
        if (version != null && !version.isBlank()) {
            query.put("version", version);
        }
        return convert(callForJson("GET", "/games/" + gameId + "/files", query, null, true, true),
                GameFileManifest.class);
    }

    /**
     * {@code GET /platforms/{platformId}/icon} — conditional binary request.
     * Pass the previous {@code ETag} as {@code ifNoneMatch} to get {@code 304} when unchanged.
     */
    public BinaryResponse getPlatformIcon(long platformId, String ifNoneMatch) {
        return binary("/platforms/" + platformId + "/icon", ifNoneMatch);
    }

    /**
     * {@code GET /media/{gameId}/{mediaType}} — conditional binary request.
     * Pass the previous {@code ETag} as {@code ifNoneMatch} to get {@code 304} when unchanged.
     */
    public BinaryResponse getMedia(long gameId, String mediaType, String ifNoneMatch) {
        if (mediaType == null || mediaType.isBlank()) {
            throw new IllegalArgumentException("mediaType is required");
        }
        return binary("/media/" + gameId + "/" + mediaType, ifNoneMatch);
    }

    // ------------------------------------------------------------------ control channel (v1 incremental)

    /**
     * Opens {@code GET /control/stream} (Server-Sent Events) and returns a handle that receives
     * {@code connected} / {@code command} events from a background daemon thread.
     * The caller owns the returned stream and must call {@link ControlStream#close()}.
     * This method never retries; reconnection and backoff are left to the caller.
     *
     * @throws FkApiException       when FK answers with an error envelope (e.g. {@code 401 UNAUTHORIZED},
     *                              {@code 403 SERVICE_DISABLED}, or {@code 404} on a server without the
     *                              {@code control} capability)
     * @throws FkTransportException when the connection cannot be established
     */
    public ControlStream openControlStream() {
        requireToken();
        URI uri = endpoint("/control/stream", null);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("Accept", "text/event-stream")
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            if (status != 200) {
                throw apiError(status, readAllAndClose(response.body()));
            }
            return new ControlStream(response.body(), mapper);
        } catch (IOException e) {
            throw new FkTransportException("Failed to open control stream: " + uri, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FkTransportException("Control stream open interrupted: " + uri, e);
        }
    }

    /**
     * {@code POST /control/{commandId}/result} — reports the execution status of a control command.
     * The endpoint is idempotent per command id, so transient failures are retried.
     */
    public CommandResultResponse postCommandResult(String commandId, CommandResult result) {
        Objects.requireNonNull(commandId, "commandId");
        Objects.requireNonNull(result, "result");
        if (commandId.isBlank()) {
            throw new IllegalArgumentException("commandId must not be blank");
        }
        JsonNode root = callForJson("POST", "/control/" + commandId + "/result", null, result, true, true);
        return convert(root, CommandResultResponse.class);
    }

    // ------------------------------------------------------------------ resumable download

    /**
     * Downloads a manifest file entry using {@code entry.fileId()}, {@code entry.sizeBytes()} and
     * {@code entry.modifiedAt()} for resume validation.
     */
    public DownloadResult downloadFile(GameFileEntry entry, Path targetFile) {
        Objects.requireNonNull(entry, "entry");
        return downloadFile(entry.fileId(), targetFile, entry.sizeBytes(), entry.modifiedAt());
    }

    /**
     * Downloads {@code GET /files/{fileId}} to {@code targetFile}.
     * <ul>
     *   <li>If {@code targetFile} already matches {@code expectedSizeBytes}/{@code expectedModifiedAt}, the
     *       download is skipped ({@link DownloadResult#skipped()} is {@code true}).</li>
     *   <li>Progress is kept in a {@code <target>.part} temporary file with a {@code .part.meta} sidecar
     *       so an interrupted download resumes with a {@code Range} request.</li>
     *   <li>On completion the temporary file is atomically moved to {@code targetFile}, the last-modified
     *       time is set to {@code expectedModifiedAt} (when provided) and the final size is verified
     *       against {@code expectedSizeBytes} (when provided).</li>
     * </ul>
     *
     * @throws FkApiException      when the server answers with an error envelope (e.g. {@code FILE_NOT_FOUND})
     * @throws FkDownloadException when a size/consistency verification or a resume range fails
     * @throws FkTransportException on network/IO failures
     */
    public DownloadResult downloadFile(String fileId, Path targetFile, Long expectedSizeBytes, Long expectedModifiedAt) {
        Objects.requireNonNull(fileId, "fileId");
        Objects.requireNonNull(targetFile, "targetFile");
        if (fileId.isBlank()) {
            throw new IllegalArgumentException("fileId must not be blank");
        }
        requireToken();
        try {
            return doDownload(fileId, targetFile.toAbsolutePath(), expectedSizeBytes, expectedModifiedAt);
        } catch (IOException e) {
            throw new FkTransportException("Download failed: " + fileId, e);
        }
    }

    private DownloadResult doDownload(String fileId, Path target, Long expectedSize, Long expectedModified)
            throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        if (isUpToDate(target, expectedSize, expectedModified)) {
            long size = Files.size(target);
            return new DownloadResult(target, size, null, true);
        }

        Path part = target.resolveSibling(target.getFileName() + ".part");
        Path metaFile = target.resolveSibling(target.getFileName() + ".part.meta");
        URI uri = endpoint("/files/" + fileId, null);
        int maxAttempts = retryPolicy.maxAttempts();
        int attempt = 1;

        while (true) {
            PartMeta meta = readPartMeta(metaFile);
            if (meta == null || !fileId.equals(meta.fileId())) {
                Files.deleteIfExists(part);
                Files.deleteIfExists(metaFile);
                meta = null;
            }
            long partSize = Files.isRegularFile(part) ? Files.size(part) : 0L;
            if (expectedSize != null && partSize > expectedSize) {
                Files.deleteIfExists(part);
                Files.deleteIfExists(metaFile);
                meta = null;
                partSize = 0L;
            }
            if (partSize == 0L) {
                Files.deleteIfExists(part);
            }
            if (expectedSize != null && partSize > 0 && partSize == expectedSize) {
                finalizeDownload(part, metaFile, target, expectedModified);
                return new DownloadResult(target, expectedSize, meta == null ? null : meta.etag(), false);
            }
            boolean resuming = partSize > 0 && meta != null;

            HttpRequest.Builder rb = HttpRequest.newBuilder(uri)
                    .timeout(requestTimeout)
                    .header("Accept", "application/octet-stream")
                    .header("Authorization", "Bearer " + token)
                    .GET();
            if (resuming) {
                rb.header("Range", "bytes=" + partSize + "-");
            }

            HttpResponse<InputStream> response;
            try {
                response = httpClient.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
            } catch (IOException e) {
                if (attempt < maxAttempts) {
                    sleepMillis(retryPolicy.delayMillis(attempt, null));
                    attempt++;
                    continue;
                }
                throw e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FkTransportException("Download interrupted: " + fileId, e);
            }

            int status = response.statusCode();
            HttpHeaders headers = response.headers();
            String etag = headers.firstValue("ETag").orElse(null);

            if (retryPolicy.isRetryableStatus(status)) {
                byte[] errorBody = readAllAndClose(response.body());
                if (attempt < maxAttempts) {
                    sleepMillis(retryPolicy.delayMillis(attempt, headers.firstValue("Retry-After").orElse(null)));
                    attempt++;
                    continue;
                }
                throw apiError(status, errorBody);
            }

            if (status == 416) {
                drainAndClose(response.body());
                Long total = parseUnsatisfiedTotal(headers.firstValue("Content-Range").orElse(null));
                Long knownTotal = total != null ? total : expectedSize;
                long current = Files.isRegularFile(part) ? Files.size(part) : 0L;
                if (current > 0 && knownTotal != null && current == knownTotal) {
                    finalizeDownload(part, metaFile, target, expectedModified);
                    return new DownloadResult(target, current, meta == null ? null : meta.etag(), false);
                }
                Files.deleteIfExists(part);
                Files.deleteIfExists(metaFile);
                if (attempt < maxAttempts) {
                    attempt++;
                    continue;
                }
                throw new FkDownloadException("Server rejected resume range (HTTP 416) for " + fileId);
            }

            if (status != 200 && status != 206) {
                byte[] errorBody = readAllAndClose(response.body());
                throw apiError(status, errorBody);
            }

            ContentRange contentRange = status == 206
                    ? parseContentRange(headers.firstValue("Content-Range").orElse(null))
                    : null;

            if (status == 206) {
                boolean consistent = contentRange != null
                        && contentRange.start() == partSize
                        && !(meta != null && meta.etag() != null && etag != null && !meta.etag().equals(etag));
                if (!consistent) {
                    // The file changed or the server answered an unexpected range: restart from scratch.
                    drainAndClose(response.body());
                    Files.deleteIfExists(part);
                    Files.deleteIfExists(metaFile);
                    if (attempt < maxAttempts) {
                        attempt++;
                        continue;
                    }
                    throw new FkDownloadException("Inconsistent resume response for " + fileId);
                }
            }

            try {
                if (status == 206) {
                    appendToFile(part, response.body());
                    if (meta == null || meta.etag() == null) {
                        writePartMeta(metaFile, fileId, etag);
                    }
                } else {
                    writeFresh(part, response.body());
                    writePartMeta(metaFile, fileId, etag);
                }
            } catch (IOException e) {
                // The stream broke mid-way; partial bytes stay in .part and the next attempt resumes.
                if (attempt < maxAttempts) {
                    sleepMillis(retryPolicy.delayMillis(attempt, null));
                    attempt++;
                    continue;
                }
                throw e;
            }

            long actual = Files.size(part);
            Long total = expectedSize;
            if (total == null) {
                if (status == 206 && contentRange != null) {
                    total = contentRange.total();
                } else if (status == 200) {
                    long contentLength = headers.firstValueAsLong("Content-Length").orElse(-1L);
                    if (contentLength >= 0) {
                        total = contentLength;
                    }
                }
            }
            if (total != null && actual != total) {
                if (attempt < maxAttempts) {
                    sleepMillis(retryPolicy.delayMillis(attempt, null));
                    attempt++;
                    continue;
                }
                Files.deleteIfExists(part);
                Files.deleteIfExists(metaFile);
                throw new FkDownloadException("Size mismatch for " + fileId + ": expected " + total
                        + " bytes but got " + actual);
            }
            finalizeDownload(part, metaFile, target, expectedModified);
            return new DownloadResult(target, actual, etag, false);
        }
    }

    private static boolean isUpToDate(Path target, Long expectedSize, Long expectedModified) {
        if (expectedSize == null && expectedModified == null) {
            return false;
        }
        if (!Files.isRegularFile(target)) {
            return false;
        }
        try {
            if (expectedSize != null && Files.size(target) != expectedSize) {
                return false;
            }
            if (expectedModified != null
                    && Files.getLastModifiedTime(target).toMillis() != expectedModified) {
                return false;
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static void finalizeDownload(Path part, Path metaFile, Path target, Long expectedModified)
            throws IOException {
        try {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.deleteIfExists(metaFile);
        if (expectedModified != null) {
            Files.setLastModifiedTime(target, FileTime.fromMillis(expectedModified));
        }
    }

    private static void appendToFile(Path path, InputStream body) throws IOException {
        try (InputStream in = body;
             OutputStream out = Files.newOutputStream(path,
                     StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE)) {
            in.transferTo(out);
        }
    }

    private static void writeFresh(Path path, InputStream body) throws IOException {
        try (InputStream in = body;
             OutputStream out = Files.newOutputStream(path,
                     StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            in.transferTo(out);
        }
    }

    private static byte[] readAllAndClose(InputStream body) {
        try (InputStream in = body) {
            return in.readAllBytes();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    private static void drainAndClose(InputStream body) {
        try (InputStream in = body) {
            in.transferTo(OutputStream.nullOutputStream());
        } catch (IOException ignored) {
            // draining is best-effort
        }
    }

    private record PartMeta(String fileId, String etag) {
    }

    private static PartMeta readPartMeta(Path metaFile) {
        if (!Files.isRegularFile(metaFile)) {
            return null;
        }
        try {
            Properties props = new Properties();
            try (InputStream in = Files.newInputStream(metaFile)) {
                props.load(in);
            }
            String fileId = props.getProperty("fileId");
            if (fileId == null || fileId.isBlank()) {
                return null;
            }
            return new PartMeta(fileId, props.getProperty("etag"));
        } catch (IOException e) {
            return null;
        }
    }

    private static void writePartMeta(Path metaFile, String fileId, String etag) throws IOException {
        Properties props = new Properties();
        props.setProperty("fileId", fileId);
        if (etag != null) {
            props.setProperty("etag", etag);
        }
        Path tmp = metaFile.resolveSibling(metaFile.getFileName() + ".tmp");
        try (OutputStream out = Files.newOutputStream(tmp,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            props.store(out, null);
        }
        Files.move(tmp, metaFile, StandardCopyOption.REPLACE_EXISTING);
    }

    private record ContentRange(long start, long end, Long total) {
    }

    private static ContentRange parseContentRange(String header) {
        if (header == null) {
            return null;
        }
        String value = header.trim();
        if (!value.regionMatches(true, 0, "bytes ", 0, 6)) {
            return null;
        }
        value = value.substring(6).trim();
        int slash = value.indexOf('/');
        if (slash < 0) {
            return null;
        }
        String rangePart = value.substring(0, slash).trim();
        String totalPart = value.substring(slash + 1).trim();
        int dash = rangePart.indexOf('-');
        if (dash < 0) {
            return null;
        }
        try {
            long start = Long.parseLong(rangePart.substring(0, dash).trim());
            long end = Long.parseLong(rangePart.substring(dash + 1).trim());
            Long total = "*".equals(totalPart) ? null : Long.parseLong(totalPart);
            return new ContentRange(start, end, total);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long parseUnsatisfiedTotal(String header) {
        if (header == null) {
            return null;
        }
        String value = header.trim();
        if (!value.regionMatches(true, 0, "bytes ", 0, 6)) {
            return null;
        }
        value = value.substring(6).trim();
        if (!value.startsWith("*/")) {
            return null;
        }
        try {
            return Long.parseLong(value.substring(2).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ internal request machinery

    private record Response(int status, HttpHeaders headers, byte[] body) {
        String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    private JsonNode callForJson(String method, String path, Map<String, String> query, Object body,
                                 boolean auth, boolean allowRetry) {
        Response response = send(method, path, query, body, auth, allowRetry, null);
        JsonNode root = parseOrNull(response.body());
        boolean ok = response.status() >= 200 && response.status() < 300;
        if (ok && root != null && root.path("success").asBoolean(false)) {
            return root;
        }
        throw apiError(response.status(), root);
    }

    private Response send(String method, String path, Map<String, String> query, Object body,
                          boolean auth, boolean allowRetry, Map<String, String> extraHeaders) {
        URI uri = endpoint(path, query);
        byte[] jsonBody = body == null ? null : toJson(body);
        int maxAttempts = allowRetry ? retryPolicy.maxAttempts() : 1;
        for (int attempt = 1; ; attempt++) {
            try {
                HttpRequest request = buildRequest(method, uri, jsonBody, auth, extraHeaders);
                HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
                int status = response.statusCode();
                if (attempt < maxAttempts && retryPolicy.isRetryableStatus(status)) {
                    sleepMillis(retryPolicy.delayMillis(attempt,
                            response.headers().firstValue("Retry-After").orElse(null)));
                    continue;
                }
                return new Response(status, response.headers(), response.body());
            } catch (IOException e) {
                if (attempt < maxAttempts) {
                    sleepMillis(retryPolicy.delayMillis(attempt, null));
                    continue;
                }
                throw new FkTransportException("Request failed: " + method + " " + uri, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FkTransportException("Request interrupted: " + method + " " + uri, e);
            }
        }
    }

    private HttpRequest buildRequest(String method, URI uri, byte[] jsonBody, boolean auth,
                                     Map<String, String> extraHeaders) {
        HttpRequest.Builder rb = HttpRequest.newBuilder(uri).timeout(requestTimeout);
        boolean acceptSet = false;
        if (extraHeaders != null) {
            for (Map.Entry<String, String> entry : extraHeaders.entrySet()) {
                if ("Accept".equalsIgnoreCase(entry.getKey())) {
                    acceptSet = true;
                }
                rb.header(entry.getKey(), entry.getValue());
            }
        }
        if (!acceptSet) {
            rb.header("Accept", "application/json");
        }
        if (auth) {
            requireToken();
            rb.header("Authorization", "Bearer " + token);
        }
        if ("GET".equals(method)) {
            rb.GET();
        } else if (jsonBody != null) {
            rb.header("Content-Type", "application/json");
            rb.POST(HttpRequest.BodyPublishers.ofByteArray(jsonBody));
        } else {
            rb.POST(HttpRequest.BodyPublishers.noBody());
        }
        return rb.build();
    }

    private void requireToken() {
        if (token == null || token.isBlank()) {
            throw new FkSdkException(
                    "No bearer token configured. Register the device first or pass the token to the client builder.");
        }
    }

    private BinaryResponse binary(String path, String ifNoneMatch) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "*/*");
        if (ifNoneMatch != null && !ifNoneMatch.isBlank()) {
            headers.put("If-None-Match", ifNoneMatch);
        }
        Response response = send("GET", path, null, null, true, true, headers);
        if (response.status() == 304) {
            return new BinaryResponse(304, null, null, response.header("ETag"));
        }
        if (response.status() == 200) {
            return new BinaryResponse(200, response.body(), response.header("Content-Type"), response.header("ETag"));
        }
        throw apiError(response.status(), parseOrNull(response.body()));
    }

    private URI endpoint(String path, Map<String, String> query) {
        StringBuilder sb = new StringBuilder(baseUrl).append(path);
        if (query != null && !query.isEmpty()) {
            char separator = '?';
            for (Map.Entry<String, String> entry : query.entrySet()) {
                if (entry.getValue() == null) {
                    continue;
                }
                sb.append(separator);
                separator = '&';
                sb.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                        .append('=')
                        .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
            }
        }
        return URI.create(sb.toString());
    }

    private static String normalizeBaseUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("baseUrl is required");
        }
        String value = raw.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (!value.endsWith(API_PREFIX)) {
            value = value + API_PREFIX;
        }
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            throw new IllegalArgumentException("baseUrl must start with http:// or https://");
        }
        URI.create(value); // validate syntax early
        return value;
    }

    private byte[] toJson(Object body) {
        try {
            return mapper.writeValueAsBytes(body);
        } catch (JsonProcessingException e) {
            throw new FkSdkException("Failed to serialize request body", e);
        }
    }

    private JsonNode parseOrNull(byte[] body) {
        if (body == null || body.length == 0) {
            return null;
        }
        try {
            return mapper.readTree(body);
        } catch (IOException e) {
            return null;
        }
    }

    private FkApiException apiError(int status, JsonNode root) {
        String code = null;
        String message = null;
        if (root != null && root.isObject()) {
            if (root.hasNonNull("code")) {
                code = root.get("code").asText();
            }
            if (root.hasNonNull("message")) {
                message = root.get("message").asText();
            }
        }
        if (code == null || code.isBlank()) {
            code = "HTTP_" + status;
        }
        if (message == null || message.isBlank()) {
            message = "HTTP " + status;
        }
        return new FkApiException(status, code, message);
    }

    private FkApiException apiError(int status, byte[] body) {
        return apiError(status, parseOrNull(body));
    }

    private <T> T convert(JsonNode root, Class<T> type) {
        try {
            return mapper.treeToValue(root, type);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new FkTransportException("Unexpected response payload for " + type.getSimpleName(), e);
        }
    }

    private <T> List<T> convertList(JsonNode root, String field, TypeReference<List<T>> type) {
        JsonNode array = root.path(field);
        if (!array.isArray()) {
            throw new FkTransportException("Malformed response: missing '" + field + "' array");
        }
        try {
            return mapper.convertValue(array, type);
        } catch (IllegalArgumentException e) {
            throw new FkTransportException("Unexpected response payload for '" + field + "'", e);
        }
    }

    private static void sleepMillis(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FkTransportException("Retry backoff interrupted", e);
        }
    }

    // ------------------------------------------------------------------ builder

    public static final class Builder {
        private String baseUrl;
        private String token;
        private HttpClient httpClient;
        private Duration connectTimeout = Duration.ofSeconds(5);
        private Duration requestTimeout = Duration.ofSeconds(30);
        private RetryPolicy retryPolicy = RetryPolicy.defaults();

        private Builder() {
        }

        /** FK host URL, e.g. {@code http://192.168.1.10:8080}. The {@code /api/agent/v1} prefix is added if missing. */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        /** Bearer token ({@code fka_...}) obtained from registration. Optional only for {@link #register}. */
        public Builder token(String token) {
            this.token = token;
            return this;
        }

        /** Custom {@link HttpClient} (e.g. with a proxy or custom SSL context). */
        public Builder httpClient(HttpClient httpClient) {
            this.httpClient = httpClient;
            return this;
        }

        /** Connect timeout used when the default HttpClient is created. */
        public Builder connectTimeout(Duration connectTimeout) {
            this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
            return this;
        }

        /** Per-request timeout. */
        public Builder requestTimeout(Duration requestTimeout) {
            this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
            return this;
        }

        /** Retry policy for 429/5xx/network errors. */
        public Builder retryPolicy(RetryPolicy retryPolicy) {
            this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
            return this;
        }

        public FkClient build() {
            return new FkClient(this);
        }
    }
}
