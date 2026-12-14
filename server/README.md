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
| `CORS_ALLOWED_ORIGINS` | Vercel app + localhost | Comma-separated allowed origins |

## Endpoints

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/api/health` | Liveness plus job queue length |
