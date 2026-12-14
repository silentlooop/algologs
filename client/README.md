# algologs client

React 18 + Vite + Tailwind 3 + Monaco + Recharts. Talks to the Spring Boot API in `server/`.

## Configuration

Copy `.env.example` to `.env.local` and adjust:

| Variable | Purpose |
| --- | --- |
| `VITE_API_BASE_URL` | Base URL of the API, e.g. `https://algologs-api.up.railway.app`. Empty = same origin (`/api`, `/ws`). |
| `DEV_BACKEND_URL` | `vite dev` only: where `/api` and `/ws` are proxied when `VITE_API_BASE_URL` is empty (default `http://localhost:8080`). |
| `VITE_MOCK_API` | `vite dev` only: `true` uses an in-browser fake backend (`src/api/dev/mockBackend.js`). Never included in production builds. |

## How results load

1. The editor `POST`s `/api/analyses` with `{ code, algorithmTypeHint }` (`null` for Auto-detect) and navigates to `/results/:jobId` right away.
2. The results page subscribes to STOMP topic `/topic/analyses/{jobId}` over SockJS (`/ws`) and calls `GET /api/analyses/{jobId}` once connected, in case events were missed.
3. `MEASUREMENT` events fill the time and memory charts point by point; `RESULT` / `ERROR` finish the page.
4. While the socket is down the page polls `GET /api/analyses/{jobId}` every 2.5 s, so refreshes and shared links always work.

## Mock scenarios (dev only)

With `VITE_MOCK_API=true npm run dev`, put a marker comment in the submitted code to pick a scenario:
`// mock:compile-error`, `// mock:timeout`, `// mock:llm-unavailable`, `// mock:mismatch`. Anything else gives a verified bubble sort result.
