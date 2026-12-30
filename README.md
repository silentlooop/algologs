# algologs

Paste a Java class and Algologs **empirically measures** how its `solve` method's running time and memory grow with input size, classifies best / average / worst time and space complexity, and shows the results live. An LLM (Google Gemini) runs in parallel to name the algorithm, give the textbook complexity, check the measurement and hint at an optimization.

**The measured result is always the primary answer. The LLM never overrides a measurement.**

## Monorepo layout

| Path | What |
| --- | --- |
| `client/` | React 18 + Vite + Tailwind 3 + Monaco + Recharts frontend (Vercel). See [`client/README.md`](client/README.md). |
| `server/` | Spring Boot 3 (Java 21, Maven): REST + STOMP API and the analysis worker, PostgreSQL + Redis. See [`server/README.md`](server/README.md). |
| `scripts/` | End-to-end checks: [`e2e.sh`](scripts/e2e.sh) (API) and [`e2e-browser/`](scripts/e2e-browser) (Playwright), plus the four [reference examples](scripts/examples). |
| `docker-compose.yml` | The whole local stack: Postgres, Redis, the server and the client dev server. |

## Architecture

```
Frontend ──POST──▶ Controller → AnalysisService → Postgres (QUEUED) + Redis LPUSH id
                                                        │
AnalysisWorker (background thread, BRPOP loop) ◀───────┘
  ├─ LLM call (parallel, CompletableFuture)
  └─ CodeRunner → javac → child JVM (Harness) ──NDJSON lines──▶ save + WebSocket push
  → classify → join LLM → verify → speedup → save (DONE) → WebSocket RESULT
```

1. **Submit.** The client `POST`s `/api/analyses` with `{ code, algorithmTypeHint }`. The server validates it (≤ 20 KB), applies the rate limit (Redis-backed Bucket4j, shared across instances), and checks the result cache (same whitespace-normalized SHA-256 finished `DONE` for the same owner within 7 days → that analysis is returned immediately). Otherwise it stores the job as `QUEUED` and pushes its id onto a bounded Redis list. Response: `202 { publicId, status, topic }`. The client navigates to `/results/:publicId` at once.
2. **Run.** `AnalysisWorker` (one loop by default, so measurements don't compete for CPU) `BRPOP`s the id. `CodeRunner` runs the `CodeGuard` static check, compiles with `javac` in a fresh temp dir and starts a **child JVM** (`-Xmx256m -Xss16m -XX:+UseSerialGC`) with the standalone `Harness`. User code never runs inside the server JVM.
3. **Measure.** The Harness finds `solve` by reflection, generates inputs for its parameter types in three shapes (`SORTED`, `RANDOM`, `REVERSED`), and walks an adaptive size ladder (n = 16, 32, … 131,072; stops when the median exceeds 300 ms). Per size: fresh input copies, 3 warm-up calls, auto-batching below 2 ms, 5 timed runs → median time (`System.nanoTime`) and median allocated bytes (`ThreadMXBean.getThreadAllocatedBytes`, minus a no-op baseline). Each result is printed as an NDJSON line.
4. **Stream.** The worker reads stdout line by line, saves every measurement and publishes it on STOMP topic `/topic/analyses/{publicId}` immediately, so the chart fills in live.
5. **LLM in parallel.** As soon as the Harness reports the parameter types, a single structured-output Gemini call (LangChain4j, temperature 0.1, JSON schema → `LlmInsight` record) starts on its own executor. It is joined after measurement, with a 20 s timeout. Failure or timeout → `llmAvailable: false`; the analysis still completes.
6. **Classify, verify, finish.** `ComplexityClassifier` fits each curve (see below), `LlmVerifier` compares the measured average/worst with the LLM's expected values (mismatches listed), `SpeedupCalculator` computes the speedup at n = 1,000. The job is saved `DONE` and a `RESULT` event carries the full result. Errors save `FAILED` with an `errorCode` and publish `ERROR`.
7. **Results page.** `/results/:publicId` loads by `GET` + STOMP (SockJS), polls while the socket is down, and survives refresh and sharing. It shows the measured best/average/worst and space with the LLM's expected values, live time and memory charts, the optimization hint and speedup, and a report table exportable as JSON or PDF.

### Classification

For each candidate f ∈ {O(1), O(log n), O(n), O(n log n), O(n²), O(n³), O(2ⁿ)} the classifier computes ratios rᵢ = measuredᵢ / f(nᵢ); the candidate whose ratios vary least (lowest coefficient of variation) wins. Sizes faster than 0.05 ms are ignored as overhead-dominated (unless that leaves fewer than three points). Confidence = 1 − best/second-best; below 0.15 the simpler class is reported with `uncertain: true`. Fewer than 5 sizes measured → `≥ O(n³) or exponential (too slow to measure further)`. Memory under 1 KB at every size → O(1); otherwise the same fit with candidates O(1) … O(n²). `best` = SORTED, `average` = RANDOM, `worst` = REVERSED (order-less input types use RANDOM for all three), `space` = RANDOM memory.

## Design decisions

- **Measure, don't guess.** Complexity comes from timing the real code at growing sizes. The LLM is advisory: it names the algorithm, gives the textbook complexity, flags disagreements and suggests (never writes) an improvement. Its speedup claim is not trusted either: the speedup is calculated from the complexity classes.
- **One app, two roles.** API and worker live in one Spring Boot app but only share Postgres and Redis, so the worker can be split out later (`WORKER_ENABLED=false` runs API only).
- **Redis for the queue and rate limits; Postgres is the source of truth.** Redis holds only transient state (queued ids, rate-limit buckets). If a worker dies mid-job, `StuckJobRecovery` resets jobs `RUNNING` for more than 3 min (max 2 retries, then `FAILED`).
- **Child JVM per job** with NDJSON over stdout: simple, language-neutral protocol (documented in [`server/docs/harness-protocol.md`](server/docs/harness-protocol.md)), real isolation from the server's heap, and a hard kill for runaway code.
- **Fixed seed per job** (the job id) so inputs, and therefore results, are reproducible.
- **Allocated bytes, not retained heap,** for memory: `getThreadAllocatedBytes` is precise and cheap per call, but it counts every allocation, including short-lived ones. See [Limits](#limits-and-known-caveats).
- **STOMP + polling fallback.** Live updates when the socket works; the page still works (and survives refresh) from `GET` alone.
- **`LlmClient` is an interface**; switching provider means adding one implementation class.

## Limits and known caveats

All limits live in [`server/src/main/resources/application.yml`](server/src/main/resources/application.yml) under `algologs.*`.

| Limit | Value |
| --- | --- |
| Max code size | 20 KB |
| Compile timeout | 15 s |
| Max median run time per size (ladder stops after) | 300 ms |
| Total job budget (child JVM hard-killed after) | 90 s |
| Child JVM heap / stack | 256 MB / 16 MB |
| Size ladder | n = 16 → 131,072, doubling |
| Warm-up / timed runs | 3 / 5 |
| LLM timeout | 20 s |
| Rate limit | signed in: 20/min, 300/day. Anonymous: 3/min, 30/day. Any IP: 60/min → HTTP 429 |
| Max queue length | 200 → HTTP 503 |
| Worker concurrency | 1 |
| Stuck-job recovery | every 2 min, `RUNNING` > 3 min → `QUEUED` (max 2 retries) |
| Result cache | 7 days |

Caveats:

- **Space is total allocated bytes per call**, not peak auxiliary memory. Algorithms that allocate and discard temporary buffers (e.g. a merge sort that creates new arrays in each merge) are measured by everything they allocate, so they can classify higher than their textbook auxiliary space. See the merge sort result below.
- **Very fast code** (e.g. binary search, tens of nanoseconds per call) is timed by batching many calls; its curve is close to the timer's noise floor, so the fit can be uncertain.
- Results depend on the machine and on JIT behaviour; noisy hosts can shift borderline fits. `confidence` and `uncertain` say how clear the fit was.
- Only one method, `solve`, is measured, with the [supported parameter types](server/docs/harness-protocol.md); everything else is rejected with a clear `errorCode`.

## Security

Defense in depth, **not a complete sandbox**. Do not expose a public instance without accepting that risk.

1. **Process isolation:** user code runs only in a child JVM with heap/stack limits, killed forcibly when the 90 s budget runs out.
2. **`CodeGuard` static check** rejects code that references `java.net`, `java.nio.file`, `java.io.File`, `FileInputStream`, `FileOutputStream`, `ProcessBuilder`, `Runtime`, `System.exit`, `Thread`, `ExecutorService`, `java.lang.reflect`, `ClassLoader`, `Unsafe`, `sun.`, `jdk.internal` (`FORBIDDEN_API`). It is a regex check on source text: it can be bypassed by sufficiently creative code and is **not** a complete sandbox. It raises the bar; the other layers limit the damage.
3. **Runner environment:** the Docker image runs as a non-root user; each job gets a fresh temp dir (always deleted) and the child gets a minimal environment, so no secrets (`GEMINI_API_KEY`, DB password) are passed to user code.
4. **Input handling:** JPA prepared statements only; Bean Validation on the request (`@NotBlank`, size limits); a bounded queue (200 → HTTP 503).
5. **Rate limiting:** per account when signed in, otherwise per anonymous browser cookie, plus a cap per client IP (HTTP 429 with `Retry-After`). A client that drops the cookie is only held to the IP cap. Bucket4j token buckets live in Redis, so limits are shared by every server instance. The client IP comes from `X-Forwarded-For`, trusting only `TRUSTED_PROXY_HOPS` proxies. If Redis cannot be reached the check **fails open**. Details in [`server/README.md`](server/README.md#rate-limiting).
6. **CORS** allows only the configured frontend origins (Vercel app + localhost by default) for `/api/**` and `/ws`.

## Sign-in

Signing in is optional. It adds a history at `/history` and higher rate limits.

- **Two ways in:** Google (the server verifies the ID token's signature, audience, expiry and `email_verified`) or a 6-digit code sent by email. Both lead to the same account when the email matches.
- **Email codes** are stored hashed in Redis: 10 minutes, single use, 5 wrong attempts. One request a minute and 5 an hour per email, 20 an hour per IP.
- **Access token:** HS256 JWT, 15 minutes, held in memory only.
- **Refresh token:** 30 days, in the `algologs_rt` cookie (`HttpOnly; Secure; SameSite=None; Path=/api/auth`), stored hashed. Every refresh replaces it; using an old one again revokes the whole session.
- **Anonymous cookie:** `algologs_cid` (1 year) identifies a browser for rate limiting.
- **CSRF:** refresh and logout require `X-Requested-With: algologs` and an allowed `Origin`. Everything else authenticates by bearer token.
- **Results are shared by link:** anyone with `/results/:publicId` can read an analysis, without seeing who ran it. Only the owner can delete it.
- **Cross-site cookies:** with the client on Vercel and the API on another domain, browsers that block third-party cookies (Safari by default) will not keep users signed in across a reload. Serving both under one domain fixes that.

### Setting it up

1. Set `JWT_SECRET` (at least 32 characters; the server does not start without it).
2. Google: create an OAuth client ID of type "Web application", add the frontend origins as authorized JavaScript origins, and set it as `GOOGLE_CLIENT_ID` (server) and `VITE_GOOGLE_CLIENT_ID` (client).
3. Email: set `RESEND_API_KEY` and an `EMAIL_FROM` address on a domain verified in Resend. Without a key, codes are printed in the server log, so always set it in production.

For a hostile multi-tenant deployment, also run the worker in its own container with no network access, a read-only filesystem and CPU/memory cgroup limits (or gVisor/Firecracker).

## Setup

### Everything with Docker Compose

```bash
docker compose up --build
```

| Service | URL |
| --- | --- |
| Frontend (Vite dev server) | http://localhost:5173 |
| API | http://localhost:8080 (`GET /api/health`) |
| PostgreSQL / Redis | `localhost:5432` / `localhost:6379` |

Copy `.env.example` to `.env` (git-ignored) to configure sign-in and AI insights. Without `RESEND_API_KEY`, read your sign-in code with `docker compose logs app`. To enable AI insights, set `GEMINI_API_KEY`. Without a key everything works and results show "AI insights unavailable" (`llmAvailable: false`).

### Environment variables

| Variable | Where | Purpose |
| --- | --- | --- |
| `JWT_SECRET` | server | Required. Signs access tokens, at least 32 characters |
| `GOOGLE_CLIENT_ID` | server | Google OAuth client ID; empty disables Google sign-in |
| `RESEND_API_KEY`, `EMAIL_FROM` | server | Sends sign-in codes; without a key they are logged |
| `VITE_GOOGLE_CLIENT_ID` | client (build time) | Same client ID; empty hides the Google button |
| `GEMINI_API_KEY` | server | Google Gemini API key; empty disables AI insights |
| `GEMINI_MODEL` | server | Gemini model (default `gemini-2.5-flash`) |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | server | PostgreSQL connection |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | server | Redis connection |
| `CORS_ALLOWED_ORIGINS` | server | Comma-separated allowed frontend origins; use exact ones, since requests carry cookies |
| `TRUSTED_PROXY_HOPS` | server | Proxies whose `X-Forwarded-For` is trusted for the client IP (default 1) |
| `WORKER_ENABLED` | server | `false` = API only, no job processing |
| `PORT` | server | HTTP port (default 8080) |
| `VITE_API_BASE_URL` | client (build time) | API base URL, e.g. `https://algologs-api.up.railway.app`; empty = same origin (`vite dev` proxies `/api` and `/ws` to `DEV_BACKEND_URL`) |

Every `algologs.*` limit can also be overridden by env var (e.g. `ALGOLOGS_QUEUE_MAXLENGTH=500`). Full list in [`server/README.md`](server/README.md).

### Without Docker for the app

```bash
docker compose up postgres redis          # dependencies
cd server && JWT_SECRET=local-dev-jwt-secret-not-for-production ./mvnw spring-boot:run   # :8080, JDK 21
npm install && npm run dev                # client on :5173 (from the repo root)
```

## Tests

```bash
cd server && ./mvnw verify      # unit + integration tests (Testcontainers needs Docker)
npm run build                   # client build
```

End-to-end, against a running stack (`docker compose up --build`):

```bash
scripts/e2e.sh                  # API: the four examples below (needs curl + jq)
cd scripts/e2e-browser && npm install && npx playwright install chromium && node run.mjs
                                # browser: live chart, refresh, export, sign-in, history
```

CI (`.github/workflows/ci.yml`) runs the server tests, the client build, and an **End-to-end** job that starts `docker compose`, runs both scripts and uploads the results JSON, screenshots and exported PDF as the `e2e-results` artifact. The results table is also written to the job summary.

## Examples and observed results

The four reference examples live in [`scripts/examples/`](scripts/examples). The numbers below come from the CI **End-to-end** job (GitHub-hosted `ubuntu-latest` runner, `docker compose up --build`, **no Gemini key**, so `llmAvailable: false` throughout). Four full runs were made on 2026-12-14; timings differ slightly between runs, classifications are noted where they changed. Curves quoted below are from one representative run.

| Example | Best | Average | Worst | Space | Confidence | Result |
| --- | --- | --- | --- | --- | --- | --- |
| [Bubble sort](scripts/examples/BubbleSort.java) (no early-exit flag) | O(n²) | O(n²) | O(n²) | O(1) | 61–79 % | as expected, all 4 runs |
| [Merge sort](scripts/examples/MergeSort.java) (new arrays per merge) | O(n) in 2 runs, O(n log n) in 2 | O(n log n) | O(n log n) | O(n) | 21–32 % | time as expected except best (see below); space O(n) in all runs |
| [Binary search](scripts/examples/BinarySearch.java) (`solve(int[] sorted, int target)`) | O(log n) | O(log n) | O(log n) | O(1) | 27–44 % | as expected, all 4 runs |
| [Infinite loop](scripts/examples/InfiniteLoop.java) | — | — | — | — | — | `FAILED`, `errorCode: TIMEOUT` ("solve did not return within the time budget (shape SORTED)"), after ~28 s |

With a Gemini key the bubble sort result additionally shows the LLM's expected best case: either O(n²) (rule 1 of the system prompt: no early-exit flag) or, if the model answers O(n), the mismatch line "Measured best case O(n²) differs from expected O(n)". `scripts/e2e.sh` accepts either.

**Bubble sort.** The SORTED shape still runs every comparison (no early exit), so best = worst = O(n²): sorted input goes 53 ns at n = 16 → 13.4 ms at n = 16,384 → 840 ms at n = 131,072 (×4 per doubling). Random input is slowest (branch mispredictions on the swap) and stops the ladder at n = 32,768 (793 ms). No allocations at any size → O(1) space.

**Merge sort, best case.** On already-sorted input every merge takes its first loop's left branch, so the SORTED curve is nearly linear: 0.26 µs at n = 16 → 1.95 ms at n = 131,072, about 12–16 ns per element across the range (log₂ n grows from 4 to 17 over the same range, but the cost per level is tiny and branch-predicted). The classifier's two best fits for this curve, O(n) and O(n log n), are close, and the winner changed between runs. This is a measurement result and was not tuned away; average (RANDOM) and worst (REVERSED) were O(n log n) in every run.

**Merge sort, space.** Memory is measured as **total allocated bytes per call** (spec), and this implementation allocates two new arrays in every merge. The RANDOM memory curve was identical in all four runs and classified **O(n)**:

| n | allocated bytes | bytes / n |
| --- | --- | --- |
| 16 | 800 | 50 |
| 64 | 3,808 | 59.5 |
| 256 | 17,376 | 67.9 |
| 1,024 | 77,792 | 76 |
| 4,096 | 344,032 | 84 |
| 16,384 | 1,507,296 | 92 |
| 65,536 | 6,553,568 | 100 |
| 131,072 | 13,631,456 | 104 |

Bytes per element grow by exactly 4 per doubling, i.e. the total is ≈ 4·n·log₂ n (one `int` copied per element per level) plus a linear term for array headers. So the true allocation growth is n log n, but with this constant the linear term dominates the ratio fit and O(n) scores best. Retained auxiliary space (the textbook answer) is O(n).

**Binary search.** Tens of nanoseconds per call (batched): 5–6 ns at n = 16 → 133 ns at n = 131,072 on RANDOM input. All points are below the 0.05 ms "overhead" threshold, so the classifier fits all of them (it falls back to every point when fewer than three are usable) and picks O(log n) with low confidence. The SORTED curve has occasional cache-related steps (e.g. 110 → 214 ns) but still fits O(log n).

**Infinite loop.** The harness splits its budget across the three shapes; a watchdog reports a `solve` call that outlives its shape's share (~28 s for the first shape) as `TIMEOUT`, and the server hard-kills the child JVM at 90 s regardless.

**Frontend** (browser check, same runs): submitting from the editor navigates to `/results/:publicId` immediately; the time chart filled in point by point from 39 STOMP `MEASUREMENT` frames before the `RESULT` frame arrived; after a reload the results page showed the same report table and all 51 chart points; **JSON** export downloaded `algologs-analysis-<id>.json` with the full result; **PDF** export rendered the printable report and opened the print dialog (CI saves it as a PDF artifact). With no Gemini key the page shows "AI insights unavailable" and `—` for expected/optimized values.
