# algologs

Paste a Java class and Algologs **empirically measures** how its `solve` method's running time and memory grow with input size, classifies best / average / worst time and space complexity, and shows the results live. An LLM runs in parallel to name the algorithm and suggest optimizations; the measured result is always the primary answer.

## Monorepo layout

- `client/`: React 18 + Vite + Tailwind frontend (deployed on Vercel)
- `server/`: Spring Boot 3 (Java 21, Maven) API + analysis worker, backed by PostgreSQL and Redis. See [`server/README.md`](server/README.md).

## Run everything locally

```bash
docker compose up --build
```

- API: http://localhost:8080 (`GET /api/health`)
- Frontend: http://localhost:5173
- Set `GEMINI_API_KEY` (in your shell or a root `.env`) to enable AI insights.

## Frontend only

From the repo root (npm workspaces):

- `npm run dev`
- `npm run build`
- `npm run preview`

## CI

`.github/workflows/ci.yml` runs `./mvnw -B verify` in `server/` (Testcontainers uses the runner's Docker) and builds the client.
