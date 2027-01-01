# fkl-sdk

[English](README.md) · **简体中文**

Frontend-Killer Agent SDK——Frontend-Killer Agent API 的官方客户端库与协议契约。

## 仓库结构

| 路径 | 说明 |
| --- | --- |
| [`docs/agent-api-v1.md`](docs/agent-api-v1.md) | Agent API v1 契约——FK、Agent 与本 SDK 的唯一权威源 |
| `pom.xml` | Maven 构建（Java 17，唯一的运行时依赖：Jackson databind） |
| `src/main/java/com/fkl/sdk/` | Java SDK 源码（`FkClient`、`RetryPolicy`、`MediaCache`、`model`、`exception`、`auth`） |
| `src/test/java/com/fkl/sdk/` | 基于进程内 Mock HTTP 服务器的 JUnit 5 测试 |

## SDK 概览

- 面向连接 Frontend-Killer（FK）实例的 Agent 的独立客户端库
- 契约优先：严格按 [`docs/agent-api-v1.md`](docs/agent-api-v1.md) 实现，与 FK 内部零共享代码（不依赖 FK 的类、数据库或配置）
- 职责：Bearer 令牌注入、令牌存储指引、429/5xx 退避重试、Range 断点续传下载（`.part` 临时文件 + `sizeBytes`/`modifiedAt` 校验）、`If-None-Match` 条件请求、媒体 / 图标缓存
- 版本策略：SDK 从 `0.x` 起步，随 Agent 的开发逐步稳定到 `1.0`；SDK 版本独立于 FK 版本，对应协议 `v1`

## 状态

- [x] Agent API v1 契约（[`docs/agent-api-v1.md`](docs/agent-api-v1.md)）
- [x] Java SDK 客户端 `0.2.0`

## Java SDK 0.2.0

### 坐标

```
groupId:    com.fkl
artifactId: fkl-sdk
version:    0.2.0
```

需要 Java 17+。运行时依赖：`com.fasterxml.jackson.core:jackson-databind:2.15.3`（仅用于 JSON——HTTP 使用 JDK 的 `java.net.http.HttpClient`）。

### 模块

| 类 | 职责 |
| --- | --- |
| `com.fkl.sdk.FkClient` | 不可变、线程安全的 API 客户端。负责基础 URL 归一化（`.../api/agent/v1`）、`Authorization: Bearer` 注入、`{success, ...}` 信封解析、错误码映射为 `FkApiException`，以及重试。 |
| `com.fkl.sdk.FkClient.Builder` | `baseUrl`、`token`、`httpClient`、`connectTimeout`（默认 5s）、`requestTimeout`（默认 30s）、`retryPolicy`（默认 `RetryPolicy.defaults()`）。 |
| `com.fkl.sdk.RetryPolicy` | 支持 `Retry-After` 的指数退避。重试 429、5xx 与传输层 I/O 错误。`POST /register` 永不重试（配对码一次性使用）。`RetryPolicy.none()` 关闭重试。 |
| `com.fkl.sdk.MediaCache` | 针对平台图标（`icons/platform-<id>.bin`）与游戏媒体（`media/<gameId>/<mediaType>.bin`）的条件 `If-None-Match` 缓存，收到 304 时复用缓存文件。 |
| `com.fkl.sdk.ControlStream` | 打开 `GET /control/stream` SSE 连接（v1 增量控制通道）。守护线程解析 `connected` / `command` 事件；由单个调用线程通过 `awaitConnected(Duration)` / `nextCommand(Duration)` 消费。重连、退避与结果上报由调用方负责。 |
| `com.fkl.sdk.auth.TokenStore` / `FileTokenStore` | 令牌持久化抽象。`FileTokenStore` 原子写入，并在 POSIX 文件系统上将文件权限限制为仅所有者可访问。 |
| `com.fkl.sdk.exception` | `FkSdkException`（基类，非受检）、`FkApiException`（`httpStatus()`、`code()`、`message`）、`FkTransportException`、`FkDownloadException`。 |
| `com.fkl.sdk.model` | 与契约 JSON 对应的 record（`RegisterRequest`、`RegisterResponse`、`MetaResponse`、`HeartbeatRequest`、`HeartbeatResponse`、`Platform`、`PlatformBios`、`BiosEntry`、`GameSummary`、`GamePage`、`GameDetail`、`GameVersion`、`GameFileManifest`、`GameFileEntry`、`BinaryResponse`、`DownloadResult`、`CachedMedia`、`ControlConnected`、`ControlCommand`、`CommandResult`、`CommandResultResponse` 等）。 |

### 接口覆盖

| 方法 | 契约接口 |
| --- | --- |
| `register(RegisterRequest)` | `POST /register`（匿名，不重试） |
| `meta()` | `GET /meta` |
| `heartbeat()` / `heartbeat(String agentVersion)` / `heartbeat(HeartbeatRequest)` | `POST /heartbeat`（v1 增量：`playableSystems`、`runningGameId`） |
| `platforms()` | `GET /platforms` |
| `platformBios(long platformId)` | `GET /platforms/{id}/bios` |
| `games(Long platformId, String search, Integer page, Integer pageSize)` | `GET /games` |
| `game(long gameId)` | `GET /games/{gameId}`（解包 `game` 对象） |
| `gameFiles(long gameId, String version)` | `GET /games/{gameId}/files?version=` |
| `getPlatformIcon(long platformId, String ifNoneMatch)` | `GET /platforms/{id}/icon`（二进制，感知 304） |
| `getMedia(long gameId, String mediaType, String ifNoneMatch)` | `GET /media/{gameId}/{mediaType}`（二进制，感知 304） |
| `downloadFile(String fileId, Path target, Long expectedSizeBytes, Long expectedModifiedAt)` / `downloadFile(GameFileEntry entry, Path target)` | `GET /files/{fileId}`，支持 `Range` 续传 |
| `openControlStream()` | `GET /control/stream`（SSE；v1 增量，不重试） |
| `postCommandResult(String commandId, CommandResult)` | `POST /control/{commandId}/result`（v1 增量，按 command id 幂等） |

在未设置令牌的客户端上调用受令牌保护的方法，会在发出任何请求之前抛出 `FkSdkException`。`withToken(newToken)` 返回一个共享相同设置的新客户端。

### 断点续传下载

`downloadFile` 会写入 `<target>.part` 以及 `<target>.part.meta` 附属文件（记录 file id 与 ETag）：

1. 若 `<target>` 已存在且 `sizeBytes` 与 `modifiedAt` 一致，则跳过下载（不发请求，`DownloadResult.skipped() == true`）。
2. 已存在的 `.part` 文件会以 `Range: bytes=<partSize>-` 续传；响应必须是 `206` 且 `Content-Range` 起点与 ETag 匹配，否则丢弃部分文件并重新开始下载。
3. `200` 响应（服务器忽略了 `Range`）会覆盖部分文件；`416` 且 `.part` 已完整时将其收尾。
4. 写入完成后校验总大小，将文件原子移动到目标位置，删除附属文件，并把最后修改时间设为 `modifiedAt`。
5. 传输中断会留下 `.part`/`.part.meta`，下次尝试时继续续传。重试（`429`/`5xx`/I/O）会消耗配置的 `maxAttempts`。

### 控制通道（v1 增量）

`openControlStream()` 连接 `GET /control/stream`（SSE）并返回 `ControlStream`：

1. `awaitConnected(timeout)` 等待 `connected` 事件（`ControlConnected`）。
2. `nextCommand(timeout)` 返回下一条指令（`ControlCommand`，目前仅 `launch`）；超时或流结束时返回 `null`。未知事件、未知字段与 `: ping` 注释会被忽略；过期指令（`command.isExpiredAt(now)`）必须以 `CommandResult.rejected(...)` 拒绝。
3. 流是单消费者模型；`close()` 释放连接。`openControlStream()` 从不重试——重连与退避由调用方负责（从 1s 起步，上限 30s）。设备离线期间 FK 不会排队指令。
4. 通过 `postCommandResult(commandId, CommandResult.accepted / running / completed / failed / rejected(message))` 上报进度；上报按 command id 幂等。
5. 仅在 `meta().hasCapability("control")` 为 `true` 时才连接。

```java
if (meta.hasCapability("control")) {
    ControlStream stream = authed.openControlStream();
    stream.awaitConnected(Duration.ofSeconds(10));
    ControlCommand cmd = stream.nextCommand(Duration.ofSeconds(30));
    if (cmd != null) {
        authed.postCommandResult(cmd.id(), CommandResult.running(null));
    }
}
```

### 快速开始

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

### 构建与测试

```
mvn test
```

测试套件针对进程内的 JDK `HttpServer` Mock 离线运行（无需 FK 实例），覆盖客户端方法、错误映射、重试行为、断点续传下载的边界情况、媒体缓存、令牌存储以及 SSE 控制流。

## 相关仓库

- [Frontend-Killer](https://github.com/fansmall2008/Frontend-Killer)——FK 主程序（实现 Agent API v1 契约的服务端）
- [fkl-hub](https://github.com/fansmall2008/fkl-hub)——桌面客户端：FK 守护、设备 Agent 与大屏幕模式 v2

## 许可证

[MIT](LICENSE)
