# algologs client

React 18 + Vite + Tailwind 3 + Monaco + Recharts. Talks to the Spring Boot API in `server/`.

## Configuration

Copy `.env.example` to `.env.local` and adjust:

| Variable | Purpose |
| --- | --- |
| `VITE_API_BASE_URL` | Base URL of the API, e.g. `https://algologs-api.up.railway.app`. Empty = same origin (`/api`, `/ws`). |
| `DEV_BACKEND_URL` | `vite dev` only: where `/api` and `/ws` are proxied when `VITE_API_BASE_URL` is empty (default `http://localhost:8080`). |
| `VITE_GOOGLE_CLIENT_ID` | Google OAuth client ID (same as the server's `GOOGLE_CLIENT_ID`). Empty hides Google sign-in. |
| `VITE_MOCK_API` | `vite dev` only: `true` uses an in-browser fake backend (`src/api/dev/mockBackend.js`). Never included in production builds. |

## How results load

1. The editor `POST`s `/api/analyses` with `{ code, algorithmTypeHint }` (`null` for Auto-detect) and navigates to `/results/:publicId` right away.
2. The results page subscribes to STOMP topic `/topic/analyses/{publicId}` over SockJS (`/ws`) and calls `GET /api/analyses/{publicId}` once connected, in case events were missed.
3. `MEASUREMENT` events fill the time and memory charts point by point; `RESULT` / `ERROR` finish the page.
4. While the socket is down the page polls `GET /api/analyses/{publicId}` every 2.5 s, so refreshes and shared links always work.

## Sign-in

The access token is kept in memory (`src/api/apiClient.js`). On load, and after a 401, the client calls `/api/auth/refresh` with the HttpOnly cookie. Only one tab refreshes at a time.

## Mock scenarios (dev only)

With `VITE_MOCK_API=true npm run dev`, put a marker comment in the submitted code to pick a scenario:
`// mock:compile-error`, `// mock:timeout`, `// mock:llm-unavailable`, `// mock:mismatch`. Anything else gives a verified bubble sort result. Mock sign-in codes are printed in the browser console, and `// mock:rate-limit` forces a 429.
