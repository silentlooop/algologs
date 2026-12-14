# algologs server

Spring Boot 3 (Java 21, Maven) application that contains both the REST/WebSocket API and the background analysis worker. It uses PostgreSQL (with Flyway migrations) for storage and Redis as the job queue.

## Run

```bash
# dependencies only
docker compose up postgres redis   # from the repo root
# then the app
./mvnw spring-boot:run
```

Or run the full stack with `docker compose up --build` from the repo root. The Docker image is based on a **full JDK** (not a JRE), because user code is compiled with `javac` and run in a child JVM. The image runs as a non-root user.

## Test

```bash
./mvnw verify
```

Integration tests use Testcontainers (Postgres + Redis) through `TestcontainersConfiguration` and are skipped when Docker is not available.

## Configuration

Every tunable (code size, timeouts, ladder sizes, child JVM limits, rate limits, queue size, worker concurrency, stuck-job recovery, result cache, CORS) lives under `algologs.*` in `src/main/resources/application.yml` and is bound to `com.algologs.config.AnalysisProperties`. Any value can be overridden through an environment variable using Spring's relaxed binding, for example `ALGOLOGS_QUEUE_MAXLENGTH=500`.

| Env var | Default | Purpose |
| --- | --- | --- |
| `PORT` | `8080` | HTTP port |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/algologs`, `algologs`, `algologs` | PostgreSQL |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `localhost`, `6379`, empty | Redis |
| `GEMINI_API_KEY` | empty | Google Gemini key (AI insights are disabled without it) |
| `GEMINI_MODEL` | `gemini-2.5-flash` | Gemini model name |
| `CORS_ALLOWED_ORIGINS` | Vercel app + localhost | Comma-separated allowed origins (patterns like `https://*.vercel.app` allowed); applies to `/api/**` and `/ws` |
| `TRUSTED_PROXY_HOPS` | `1` | Reverse proxies in front of the app whose `X-Forwarded-For` entries are trusted for the client IP (Railway = 1; `0` = use the socket address) |

## Endpoints

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/api/analyses` | Body `{ "code": "...", "algorithmTypeHint": "Sorting" \| null }` → `202 { "jobId": 17, "status": "QUEUED", "topic": "/topic/analyses/17" }`. On a result-cache hit (same whitespace-normalized code finished `DONE` in the last 7 days) the existing `jobId` is returned with `status: "DONE"` and nothing is queued. |
| GET | `/api/analyses/{id}` | Full `AnalysisResultDto` in any status (polling fallback) |
| GET | `/api/health` | `{ "status": "UP", "queueLength": n }` (`-1` if Redis is unreachable) |

Errors use one body shape, `ErrorResponse { status, error, message, fieldErrors?, timestamp }`:

| Status | `error` | When |
| --- | --- | --- |
| 400 | `VALIDATION_FAILED` / `MALFORMED_REQUEST` / `BAD_PARAMETER` | blank code, code over 20 KB (UTF-8 bytes), hint over 50 chars, bad JSON, non-numeric id |
| 404 | `NOT_FOUND` | unknown analysis id |
| 429 | `RATE_LIMITED` | more than 5 submissions/min or 50/day from one client IP (`Retry-After` header set) |
| 503 | `QUEUE_FULL` | 200 jobs already queued (`Retry-After: 60`) |

### Live progress (STOMP)

Connect to `/ws` (SockJS) and subscribe to `/topic/analyses/{id}`. Events are flat JSON objects with a `type`; fields that don't apply are omitted:

| `type` | Fields |
| --- | --- |
| `STATUS` | `jobId`, `status` (e.g. `RUNNING`) |
| `MEASUREMENT` | `jobId`, `shape`, `n`, `timeMs`, `memoryBytes` |
| `RESULT` | `jobId`, `status`, `result` (the full `AnalysisResultDto`) |
| `ERROR` | `jobId`, `status: "FAILED"`, `errorCode`, `errorMessage` |

Only the server publishes; client `SEND`s to `/topic/**` are dropped. The worker publishes through `ProgressPublisher` (`publishStatus`, `publishMeasurement`, `publishResult`, `publishError`).

### Queue

`QueueService` keeps analysis ids in a Redis list (`algologs.queue.key`). `enqueue` is an atomic bounded `LPUSH` (Lua) that throws `QueueFullException` at `max-length`; `requeue` ignores the bound (for already-accepted jobs, e.g. stuck-job recovery); `dequeue(Duration)` is a blocking `BRPOP` for the worker loop (keep the timeout to a few seconds, below the Redis command timeout); `length()` feeds `/api/health`.
