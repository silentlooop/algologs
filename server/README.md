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

End-to-end checks against the full `docker compose` stack live in the repo root's [`scripts/`](../scripts) (`e2e.sh` for the API, `e2e-browser/` for the client) and run in CI; see the [root README](../README.md#tests).

## Configuration

Every tunable (code size, timeouts, ladder sizes, child JVM limits, rate limits, queue size, worker concurrency, stuck-job recovery, result cache, CORS) lives under `algologs.*` in `src/main/resources/application.yml` and is bound to `com.algologs.config.AnalysisProperties`. Any value can be overridden through an environment variable using Spring's relaxed binding, for example `ALGOLOGS_QUEUE_MAXLENGTH=500`.

| Env var | Default | Purpose |
| --- | --- | --- |
| `PORT` | `8080` | HTTP port |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/algologs`, `algologs`, `algologs` | PostgreSQL |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `localhost`, `6379`, empty | Redis |
| `GEMINI_API_KEY` | empty | Google Gemini key (AI insights are disabled without it) |
| `JWT_SECRET` | none, required | Signs access tokens (HS256), at least 32 characters |
| `GOOGLE_CLIENT_ID` | empty | Audience of accepted Google ID tokens |
| `RESEND_API_KEY` | empty | Sends sign-in codes; without it they are logged |
| `EMAIL_FROM` | `Algologs <onboarding@resend.dev>` | Sender of the code email |
| `GEMINI_MODEL` | `gemini-2.5-flash` | Gemini model name |
| `CORS_ALLOWED_ORIGINS` | Vercel app + localhost | Comma-separated allowed origins; applies to `/api/**` and `/ws`. Requests carry cookies, so list exact origins: a wildcard such as `https://*.vercel.app` would let any site on that domain act as a signed-in user |
| `TRUSTED_PROXY_HOPS` | `1` | Reverse proxies in front of the app whose `X-Forwarded-For` entries are trusted for the client IP (Railway = 1; `0` = use the socket address) |
| `WORKER_ENABLED` | `true` | Run the background analysis worker and stuck-job recovery in this instance (`false` = API only) |

## Endpoints

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/api/analyses` | Body `{ "code": "...", "algorithmTypeHint": "Sorting" \| null }` → `202 { "publicId": "<uuid>", "status": "QUEUED", "topic": "/topic/analyses/<uuid>" }`. On a result-cache hit (same whitespace-normalized code finished `DONE` in the last 7 days) the existing `publicId` is returned with `status: "DONE"` and nothing is queued. |
| GET | `/api/analyses/{publicId}` | Full `AnalysisResultDto` in any status (polling fallback) |
| POST | `/api/auth/otp/request` | `{ email }` → 202 for any address |
| POST | `/api/auth/otp/verify` | `{ email, code }` → `{ accessToken, expiresIn, user }` and the refresh cookie |
| POST | `/api/auth/google` | `{ idToken }` → same as verify |
| POST | `/api/auth/refresh` | Rotates the refresh cookie and returns a new access token |
| POST | `/api/auth/logout` | Revokes the session → 204 |
| GET | `/api/me` | The signed-in user (bearer token) |
| GET | `/api/me/analyses` | `?page=&size=` → the user's analyses, newest first |
| DELETE | `/api/me/analyses/{publicId}` | 204; 404 if not yours, 409 while queued or running |
| GET | `/api/health` | `{ "status": "UP", "queueLength": n }` (`-1` if Redis is unreachable) |

Errors use one body shape, `ErrorResponse { status, error, message, fieldErrors?, timestamp }`:

| Status | `error` | When |
| --- | --- | --- |
| 400 | `VALIDATION_FAILED` / `MALFORMED_REQUEST` / `BAD_PARAMETER` | blank code, code over 20 KB (UTF-8 bytes), hint over 50 chars, bad JSON, non-numeric id |
| 404 | `NOT_FOUND` | unknown analysis id |
| 429 | `RATE_LIMITED` | over a [rate limit](#rate-limiting) (`Retry-After` header set) |
| 503 | `QUEUE_FULL` | 200 jobs already queued (`Retry-After: 60`) |

### Live progress (STOMP)

Connect to `/ws` (SockJS) and subscribe to `/topic/analyses/{publicId}`. Events are flat JSON objects with a `type`; fields that don't apply are omitted:

| `type` | Fields |
| --- | --- |
| `STATUS` | `publicId`, `status` (e.g. `RUNNING`) |
| `MEASUREMENT` | `publicId`, `shape`, `n`, `timeMs`, `memoryBytes` |
| `RESULT` | `publicId`, `status`, `result` (the full `AnalysisResultDto`) |
| `ERROR` | `publicId`, `status: "FAILED"`, `errorCode`, `errorMessage` |

Only the server publishes; client `SEND`s to `/topic/**` are dropped. The worker publishes through `ProgressPublisher` (`publishStatus`, `publishMeasurement`, `publishResult`, `publishError`).

### Rate limiting

`POST /api/analyses` is limited under `algologs.rate-limit.*`:

| Who | Per minute | Per day | Redis key |
| --- | --- | --- | --- |
| Signed in | 20 | 300 | `rl:user:<id>` |
| Anonymous (`algologs_cid` cookie) | 3 | 30 | `rl:client:<id>` |
| Any client IP | 60 | — | `rl:ip:<ip>` |

The client IP comes from `X-Forwarded-For`, trusting `TRUSTED_PROXY_HOPS` proxies (Railway = 1). Responses carry `X-RateLimit-Remaining`.

- **Storage:** `RateLimiter` keeps Bucket4j token buckets in Redis through Bucket4j's Lettuce `ProxyManager` (`bucket4j_jdk17-lettuce`), so limits are shared by every instance and survive restarts.
- **Connection:** `RateLimitBucketStore` opens its own connection from the Lettuce `RedisClient` Spring Boot builds from `spring.data.redis.*` (`REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD`). It connects on first use, so the app starts without Redis. Standalone Redis only.
- **Expiry:** keys get a TTL (`basedOnTimeForRefillingBucketUpToMax`): an idle key expires about 10 s after its bucket would be full again (at most about a day). Changed limits therefore apply once a key expires.
- **Over the limit:** HTTP 429 `RATE_LIMITED` with `Retry-After` (seconds until a token is available).
- **Redis unavailable (fail open):** if the check fails (no connection, or no reply within 2 s), the request is allowed and a `WARN` is logged (`Rate limit check skipped ...`). Submissions need Redis for the job queue anyway, so they fail there with a 5xx instead of a misleading 429.

### Queue

`QueueService` keeps analysis ids in a Redis list (`algologs.queue.key`). `enqueue` is an atomic bounded `LPUSH` (Lua) that throws `QueueFullException` at `max-length`; `requeue` ignores the bound (for already-accepted jobs, e.g. stuck-job recovery); `dequeue(Duration)` is a blocking `BRPOP` for the worker loop (keep the timeout to a few seconds, below the Redis command timeout); `length()` feeds `/api/health`.

### Worker

`AnalysisWorker` starts with the application (`algologs.worker.enabled`) and runs `algologs.worker.concurrency` loops (default 1, so measurements don't compete for CPU). Each loop `BRPOP`s a job id and:

1. marks the job `RUNNING` (`started_at`) and publishes `STATUS`;
2. runs `CodeRunner`: `CodeGuard` static check (`FORBIDDEN_API`, `NO_PUBLIC_CLASS`; not a complete sandbox), `javac` in a fresh temp dir (`COMPILE_ERROR` with javac's output, 15 s timeout), then the harness in a child JVM (`java -Xmx256m -Xss16m -XX:+UseSerialGC -cp <tempDir> com.algologs.harness.Harness <ClassName> <configJson>`) with a minimal environment (no server env vars or secrets);
3. starts the LLM call in parallel as soon as the harness reports `START` (with `solve`'s parameter types and the user's category hint);
4. saves and publishes every `MEASUREMENT` line as it arrives;
5. classifies best = `SORTED`, average = `RANDOM`, worst = `REVERSED` (order-less types use `RANDOM` for all three), space = `RANDOM` memory; joins the LLM (20 s timeout), verifies and computes the speedup;
6. saves `DONE` (`finished_at`) and publishes `RESULT`. Any failure saves `FAILED` with an `errorCode` and publishes `ERROR`.

The 90 s job budget covers compilation and measurement; when it runs out, the child's process tree is killed forcibly (`TIMEOUT`). Inside the child, the harness splits its share of the budget evenly across the shapes still to measure, and a watchdog reports a single `solve` call that outlives its shape's share as `TIMEOUT` ("solve did not return within the time budget"). So an infinite loop on the first shape fails after roughly a third of the budget (~28 s in CI), and the 90 s hard kill is the backstop. The temp dir is always deleted. On shutdown, jobs in flight are aborted and put back on the queue.

`StuckJobRecovery` runs every 2 min and resets jobs `RUNNING` for more than 3 min to `QUEUED` (requeued); after 2 retries the job is `FAILED` with `TIMEOUT`.
