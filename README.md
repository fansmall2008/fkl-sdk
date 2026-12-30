# fkl-sdk

Frontend-Killer Agent SDK — the official client library and protocol contract for the Frontend-Killer Agent API.

## Repository layout

| Path | Description |
| --- | --- |
| [`docs/agent-api-v1.md`](docs/agent-api-v1.md) | Agent API v1 contract — the single source of truth for FK, agents and this SDK |

## SDK overview

- Standalone client library for agents connecting to a Frontend-Killer (FK) instance
- Contract-first: implemented strictly from [`docs/agent-api-v1.md`](docs/agent-api-v1.md), with zero shared code with FK internals (no dependency on FK classes, database or configuration)
- Responsibilities: bearer token injection, token storage guidance, 429/5xx backoff retries, Range resumable downloads (`.part` temp file + `sizeBytes`/`modifiedAt` verification), `If-None-Match` conditional requests, media/icon caching
- Versioning: SDK releases start at `0.x` and stabilise to `1.0` alongside agent development; the SDK version is independent of FK versions and pairs with protocol `v1`

## Status

- [x] Agent API v1 contract ([`docs/agent-api-v1.md`](docs/agent-api-v1.md))
- [ ] Java SDK client (planned)

## Related

- [Frontend-Killer](https://github.com/fansmall2008/Frontend-Killer) — FK main application (implements the server side of the Agent API v1 contract)

## License

[MIT](LICENSE)
