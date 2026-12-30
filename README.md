# fkl-sdk

Frontend-Killer Agent SDK — the official client library and protocol contract for the Frontend-Killer Agent API.

## Repository layout

| Path | Description |
| --- | --- |
| [`docs/agent-api-v1.md`](docs/agent-api-v1.md) | Agent API v1 contract — the single source of truth for FK, agents and this SDK |
| `pom.xml` | Maven build (Java 17, single runtime dependency: Jackson databind) |
| `src/main/java/com/fkl/sdk/` | Java SDK sources (`FkClient`, `RetryPolicy`, `MediaCache`, `model`, `exception`, `auth`) |
| `src/test/java/com/fkl/sdk/` | JUnit 5 tests against an in-process mock HTTP server |

## SDK overview

- Standalone client library for agents connecting to a Frontend-Killer (FK) instance
- Contract-first: implemented strictly from [`docs/agent-api-v1.md`](docs/agent-api-v1.md), with zero shared code with FK internals (no dependency on FK classes, database or configuration)
- Responsibilities: bearer token injection, token storage guidance, 429/5xx backoff retries, Range resumable downloads (`.part` temp file + `sizeBytes`/`modifiedAt` verification), `If-None-Match` conditional requests, media/icon caching
- Versioning: SDK releases start at `0.x` and stabilise to `1.0` alongside agent development; the SDK version is independent of FK versions and pairs with protocol `v1`

## Status

- [x] Agent API v1 contract ([`docs/agent-api-v1.md`](docs/agent-api-v1.md))
- [x] Java SDK client `0.1.0`

## Java SDK 0.1.0

### Coordinates

```
groupId:    com.fkl
artifactId: fkl-sdk
version:    0.1.0
```

Requires Java 17+. Runtime dependency: `com.fasterxml.jackson.core:jackson-databind:2.15.3` (JSON only — HTTP uses the JDK `java.net.http.HttpClient`).

### Modules

| Class | Responsibility |
| --- | --- |
| `com.fkl.sdk.FkClient` | Immutable, thread-safe API client. Handles base URL normalisation (`.../api/agent/v1`), `Authorization: Bearer` injection, `{success, ...}` envelope parsing, error-code mapping to `FkApiException`, and retries. |
| `com.fkl.sdk.FkClient.Builder` | `baseUrl`, `token`, `httpClient`, `connectTimeout` (default 5s), `requestTimeout` (default 30s), `retryPolicy` (default `RetryPolicy.defaults()`). |
| `com.fkl.sdk.RetryPolicy` | Exponential backoff with `Retry-After` support. Retries 429, 5xx and transport I/O errors. `POST /register` is never retried (pair codes are single-use). `RetryPolicy.none()` disables retries. |
| `com.fkl.sdk.MediaCache` | Conditional `If-None-Match` cache for platform icons (`icons/platform-<id>.bin`) and game media (`media/<gameId>/<mediaType>.bin`), reusing the cached file on 304. |
| `com.fkl.sdk.auth.TokenStore` / `FileTokenStore` | Token persistence abstraction. `FileTokenStore` writes atomically and restricts file permissions to the owner on POSIX file systems. |
| `com.fkl.sdk.exception` | `FkSdkException` (base, unchecked), `FkApiException` (`httpStatus()`, `code()`, `message`), `FkTransportException`, `FkDownloadException`. |
| `com.fkl.sdk.model` | Records mirroring the contract JSON (`RegisterRequest`, `RegisterResponse`, `MetaResponse`, `HeartbeatResponse`, `Platform`, `PlatformBios`, `BiosEntry`, `GameSummary`, `GamePage`, `GameDetail`, `GameVersion`, `GameFileManifest`, `GameFileEntry`, `BinaryResponse`, `DownloadResult`, `CachedMedia`, ...). |

### Endpoint coverage

| Method | Contract endpoint |
| --- | --- |
| `register(RegisterRequest)` | `POST /register` (anonymous, not retried) |
| `meta()` | `GET /meta` |
| `heartbeat()` / `heartbeat(String agentVersion)` | `POST /heartbeat` |
| `platforms()` | `GET /platforms` |
| `platformBios(long platformId)` | `GET /platforms/{id}/bios` |
| `games(Long platformId, String search, Integer page, Integer pageSize)` | `GET /games` |
| `game(long gameId)` | `GET /games/{gameId}` (unwraps the `game` object) |
| `gameFiles(long gameId, String version)` | `GET /games/{gameId}/files?version=` |
| `getPlatformIcon(long platformId, String ifNoneMatch)` | `GET /platforms/{id}/icon` (binary, 304-aware) |
| `getMedia(long gameId, String mediaType, String ifNoneMatch)` | `GET /media/{gameId}/{mediaType}` (binary, 304-aware) |
| `downloadFile(String fileId, Path target, Long expectedSizeBytes, Long expectedModifiedAt)` / `downloadFile(GameFileEntry entry, Path target)` | `GET /files/{fileId}` with `Range` resume |

Calling a token-protected method on a client without a token throws `FkSdkException` before any request is sent. `withToken(newToken)` returns a new client sharing the same settings.

### Resumable downloads

`downloadFile` writes to `<target>.part` plus a `<target>.part.meta` sidecar (file id and ETag):

1. If `<target>` already exists with matching `sizeBytes` and `modifiedAt`, the download is skipped (no request sent, `DownloadResult.skipped() == true`).
2. An existing `.part` file resumes with `Range: bytes=<partSize>-`; the response must be `206` with a matching `Content-Range` start and ETag, otherwise the partial file is discarded and the download restarts.
3. `200` responses (server ignored `Range`) overwrite the partial file; `416` with a complete `.part` finalises it.
4. After writing, the total size is verified, the file is moved into place atomically, the sidecar is removed and the last-modified time is set to `modifiedAt`.
5. Interrupted transfers leave `.part`/`.part.meta` behind so the next attempt resumes. Retries (`429`/`5xx`/I/O) consume the configured `maxAttempts`.

### Quick start

```java
FkClient client = FkClient.builder()
        .baseUrl("http://fk-host:8080")
        .build();

// Pair once using the one-time code generated in the FK web UI.
RegisterResponse reg = client.register(new RegisterRequest("ABCD-EFGH", "living-room", "linux", "x86_64", "fk-agent-host", "0.1.0"));
FileTokenStore tokens = new FileTokenStore(Path.of("/var/lib/fk-agent/token"));
tokens.save(reg.token());

FkClient authed = client.withToken(tokens.load().orElseThrow());

MetaResponse meta = authed.meta();
for (Platform p : authed.platforms()) {
    System.out.println(p.id() + " " + p.name() + " (" + p.gameCount() + " games)");
}

GameDetail detail = authed.game(42L);
GameFileManifest manifest = authed.gameFiles(42L, "chd");
Path romDir = Path.of("/data/roms/psx");
Files.createDirectories(romDir);

for (GameFileEntry file : manifest.files()) {
    DownloadResult r = authed.downloadFile(file, romDir.resolve(file.relativePath()));
    System.out.println(r.file() + " (" + r.sizeBytes() + " bytes, skipped=" + r.skipped() + ")");
}

MediaCache cache = new MediaCache(Path.of("/var/lib/fk-agent/cache"));
CachedMedia cover = cache.gameMedia(authed, 42L, "box-2D");
```

### Build and test

```
mvn test
```

The test suite runs offline against an in-process JDK `HttpServer` mock (no FK instance required) and covers the client methods, error mapping, retry behaviour, resumable download edge cases, media cache and token store.

## Related

- [Frontend-Killer](https://github.com/fansmall2008/Frontend-Killer) — FK main application (implements the server side of the Agent API v1 contract)
- [fkl-agent](https://github.com/fansmall2008/fkl-agent) — agent implementation (planned)

## License

[MIT](LICENSE)
