// The one place the app talks HTTP to the Algologs API.
//
// - Holds the access token in memory only (never localStorage / sessionStorage).
// - Adds `Authorization: Bearer …` when signed in and always sends cookies (`credentials: 'include'`):
//   the refresh cookie lives on /api/auth and the anonymous client-id cookie keys the rate limiter.
// - On a 401 it refreshes the session once (concurrent 401s share one refresh), then retries the
//   request once. If the refresh fails the session is cleared locally.
//
// In `vite dev` with VITE_MOCK_API=true requests go to an in-browser fake backend instead of the
// network. In production builds `import.meta.env.DEV` is statically false, so the mock module is
// never imported or bundled.

export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || '').replace(/\/+$/, '');

export const USE_MOCK_API = import.meta.env.DEV && import.meta.env.VITE_MOCK_API === 'true';

const mockFetchPromise = USE_MOCK_API ? import('./dev/mockBackend.js').then((m) => m.mockFetch) : null;

const CSRF_HEADERS = { 'X-Requested-With': 'algologs' };

export class ApiError extends Error {
  constructor(message, status, body, { retryAfter = null } = {}) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.body = body;
    /** Machine-readable error code from the server's ErrorResponse (`error`), e.g. OTP_INVALID. */
    this.code = body?.error ?? null;
    /** Seconds from the Retry-After header, when present. */
    this.retryAfter = retryAfter;
  }
}

// ---------------------------------------------------------------------------------------------
// Session state (memory only)
// ---------------------------------------------------------------------------------------------

let session = { accessToken: null, user: null };
const listeners = new Set();

function setSession(next) {
  session = next;
  listeners.forEach((listener) => listener(session));
}

/** Subscribe to session changes ({ accessToken, user }). Returns an unsubscribe function. */
export function onSessionChange(listener) {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function getSession() {
  return session;
}

/** Store the result of a successful login / refresh: { accessToken, expiresIn, user }. */
export function applyAuthResponse(body) {
  if (!body?.accessToken) {
    throw new ApiError('The server returned an invalid sign-in response.', 500, body);
  }
  setSession({ accessToken: body.accessToken, user: body.user ?? null });
  return body;
}

export function clearSession() {
  if (session.accessToken || session.user) {
    setSession({ accessToken: null, user: null });
  }
}

// ---------------------------------------------------------------------------------------------
// Low-level fetch
// ---------------------------------------------------------------------------------------------

async function rawFetch(path, init) {
  const doFetch = mockFetchPromise ? await mockFetchPromise : fetch;
  try {
    return await doFetch(`${API_BASE_URL}${path}`, { credentials: 'include', ...init });
  } catch {
    throw new ApiError('Could not reach the server. Check your connection and try again.', 0, null);
  }
}

async function readBody(response) {
  const text = await response.text();
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

function parseRetryAfter(response) {
  const value = response.headers.get('Retry-After');
  if (!value) return null;
  const seconds = Number(value);
  if (Number.isFinite(seconds)) return Math.max(0, Math.ceil(seconds));
  const date = Date.parse(value);
  return Number.isNaN(date) ? null : Math.max(0, Math.ceil((date - Date.now()) / 1000));
}

export function describeHttpError(status, body) {
  const serverMessage = body?.message || body?.errorMessage || (typeof body?.error === 'string' && !/^[A-Z_]+$/.test(body.error) ? body.error : null);
  if (status === 429) {
    return serverMessage || 'Too many requests. Please wait a moment and try again.';
  }
  if (status === 503) {
    return serverMessage || 'The analysis queue is full right now. Please try again in a minute.';
  }
  if (status === 404) {
    return serverMessage || 'Not found.';
  }
  if (status === 401) {
    return serverMessage || 'Please sign in to continue.';
  }
  if (status === 400 || status === 413) {
    return serverMessage || 'The request was rejected. Please check your input and try again.';
  }
  return serverMessage || `The server responded with an error (${status}).`;
}

async function toResult(response) {
  const body = await readBody(response);
  if (!response.ok) {
    throw new ApiError(describeHttpError(response.status, body), response.status, body, {
      retryAfter: parseRetryAfter(response),
    });
  }
  return body;
}

// ---------------------------------------------------------------------------------------------
// Refresh (deduplicated)
// ---------------------------------------------------------------------------------------------

let refreshPromise = null;

/**
 * POST /api/auth/refresh with the HttpOnly cookie. Concurrent callers share one request, so the
 * rotating refresh token is only ever spent once. Resolves to the new session, or null (and the
 * local session is cleared) if there is no valid refresh cookie.
 */
export function refreshSession() {
  if (!refreshPromise) {
    const refresh = async () => {
      try {
        const response = await rawFetch('/api/auth/refresh', { method: 'POST', headers: { Accept: 'application/json', ...CSRF_HEADERS } });
        const body = await toResult(response);
        applyAuthResponse(body);
        return session;
      } catch {
        clearSession();
        return null;
      }
    };
    // Tabs share the cookie and the server treats a reused refresh token as theft, so only one tab
    // refreshes at a time.
    const locked = navigator.locks ? navigator.locks.request('algologs-refresh', refresh) : refresh();
    refreshPromise = locked.finally(() => {
      refreshPromise = null;
    });
  }
  return refreshPromise;
}

// ---------------------------------------------------------------------------------------------
// Public request helper
// ---------------------------------------------------------------------------------------------

/**
 * JSON request against the API.
 * options: { method, body (object → JSON), headers, csrf (adds X-Requested-With), auth (default
 * true: send the bearer token and refresh-and-retry on 401) }
 */
export async function apiRequest(path, { method = 'GET', body, headers, csrf = false, auth = true } = {}) {
  const send = (token) =>
    rawFetch(path, {
      method,
      headers: {
        Accept: 'application/json',
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(csrf ? CSRF_HEADERS : {}),
        ...(auth && token ? { Authorization: `Bearer ${token}` } : {}),
        ...headers,
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });

  const tokenUsed = auth ? session.accessToken : null;
  let response = await send(tokenUsed);

  if (response.status === 401 && auth) {
    // Another request may already have refreshed while this one was in flight; only refresh if the
    // token we sent is still the current one.
    if (session.accessToken === tokenUsed) {
      await refreshSession();
    }
    // Retry once with whatever we have now: a fresh token, or none (signed out locally, so
    // optional-auth endpoints proceed anonymously and signed-in-only ones return 401 again).
    if (session.accessToken !== tokenUsed || tokenUsed) {
      response = await send(session.accessToken);
    }
  }

  return toResult(response);
}
