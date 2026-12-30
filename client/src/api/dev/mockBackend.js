// DEV ONLY — an in-browser fake of the Algologs backend, used when running `vite` with
// VITE_MOCK_API=true. It is imported dynamically behind `import.meta.env.DEV` (see apiClient.js),
// so it is never part of a production build.
//
// `mockFetch` stands in for `window.fetch`, so the real apiClient (bearer header, 401 → refresh →
// retry, CSRF header, credentials) runs unchanged against it. It follows the documented contract:
//
//   POST   /api/analyses                 → { publicId, status, topic } (429 + Retry-After when limited)
//   GET    /api/analyses/{publicId}      → AnalysisResultDto (no user / client / IP fields)
//   POST   /api/auth/otp/request         → 202, same body for any email; 429 on cooldown / caps
//   POST   /api/auth/otp/verify          → { accessToken, expiresIn, user } or 400 OTP_INVALID /
//                                          OTP_EXPIRED / OTP_TOO_MANY_ATTEMPTS
//   POST   /api/auth/google              → { accessToken, expiresIn, user }
//   POST   /api/auth/refresh             → rotates the (simulated) HttpOnly cookie; 401 without one,
//                                          403 without `X-Requested-With: algologs`
//   POST   /api/auth/logout              → 204
//   GET    /api/me                       → user (401 if not signed in)
//   GET    /api/me/analyses?page&size    → Spring Page JSON, newest first
//   DELETE /api/me/analyses/{publicId}   → 204, or 404 if it is not yours
//
// Live progress is simulated by `subscribeToAnalysis` (STOMP events STATUS / MEASUREMENT /
// RESULT / ERROR). A job's state is a pure function of its scenario and start time, so refreshing
// /results/:publicId resumes where it was.
//
// Pick a scenario by putting a marker comment in the submitted code:
//   // mock:compile-error   → FAILED with COMPILE_ERROR
//   // mock:timeout         → some measurements, then FAILED with TIMEOUT
//   // mock:llm-unavailable → merge sort result with llmAvailable: false
//   // mock:mismatch        → quick sort result where the LLM disagrees with the measurement
//   // mock:rate-limit      → 429 RATE_LIMITED straight away
//   (anything else)         → bubble sort result, verified
//
// Email codes are printed to the browser console (like the server's LoggingEmailSender).
// Dev helpers on `window.__algologsMock`: lastOtp(email), expireAccessTokens(), reset().

const STORAGE_KEY = 'algologs-mock-jobs-v2';
const SHAPES = ['SORTED', 'RANDOM', 'REVERSED'];
const QUEUED_MS = 800;
const COMPILE_MS = 900;
const STEP_MS = 180;
const CLASSIFY_MS = 1200;

const PROFILES = {
  bubble: {
    time: (n, shape) => 4.5e-6 * n * n * { SORTED: 0.55, RANDOM: 1, REVERSED: 1.3 }[shape],
    memory: () => 48,
  },
  merge: {
    time: (n, shape) => 6e-5 * n * Math.log2(n) * { SORTED: 0.8, RANDOM: 1, REVERSED: 0.85 }[shape],
    memory: (n) => 4.2 * n + 64,
  },
  quick: {
    time: (n, shape) => (shape === 'RANDOM' ? 7e-5 * n * Math.log2(n) : 3e-6 * n * n * (shape === 'SORTED' ? 1 : 1.1)),
    memory: (n) => 24 * Math.log2(n) + 32,
  },
};

const SCENARIOS = {
  done: {
    profile: 'bubble',
    result: {
      algorithmName: 'Bubble Sort',
      category: 'SORTING',
      measured: { best: 'O(n²)', average: 'O(n²)', worst: 'O(n²)', space: 'O(1)' },
      expected: { best: 'O_N2', average: 'O_N2', worst: 'O_N2', space: 'O_1' },
      optimized: { best: 'O_N_LOG_N', average: 'O_N_LOG_N', worst: 'O_N_LOG_N', space: 'O_N' },
      confidence: 0.86,
      uncertain: false,
      llmAvailable: true,
      verified: true,
      mismatches: [],
      hint: 'Divide the array in halves, sort each half, and merge the sorted halves; this avoids comparing every pair of elements.',
      speedup: { factor: 100.3, atN: 1000 },
    },
  },
  mismatch: {
    profile: 'quick',
    result: {
      algorithmName: 'Quick Sort',
      category: 'SORTING',
      measured: { best: 'O(n²)', average: 'O(n log n)', worst: 'O(n²)', space: 'O(log n)' },
      expected: { best: 'O_N_LOG_N', average: 'O_N_LOG_N', worst: 'O_N_LOG_N', space: 'O_LOG_N' },
      optimized: { best: 'O_N_LOG_N', average: 'O_N_LOG_N', worst: 'O_N_LOG_N', space: 'O_LOG_N' },
      confidence: 0.12,
      uncertain: true,
      llmAvailable: true,
      verified: false,
      mismatches: [
        { case: 'best', measured: 'O(n²)', expected: 'O(n log n)' },
        { case: 'worst', measured: 'O(n²)', expected: 'O(n log n)' },
      ],
      hint: 'Choosing the first element as pivot degrades on already sorted input; pick a random or median-of-three pivot instead.',
      speedup: { factor: 100.3, atN: 1000 },
    },
  },
  'llm-unavailable': {
    profile: 'merge',
    result: {
      algorithmName: null,
      category: null,
      measured: { best: 'O(n log n)', average: 'O(n log n)', worst: 'O(n log n)', space: 'O(n)' },
      expected: null,
      optimized: null,
      confidence: 0.74,
      uncertain: false,
      llmAvailable: false,
      verified: null,
      mismatches: [],
      hint: null,
      speedup: null,
    },
  },
  'compile-error': {
    profile: 'bubble',
    failAfterPoints: 0,
    errorCode: 'COMPILE_ERROR',
    errorMessage:
      "BubbleSort.java:7: error: ';' expected\n                    int temp = arr[j]\n                                     ^\nBubbleSort.java:12: error: cannot find symbol\n        return sorted;\n               ^\n  symbol:   variable sorted\n  location: class BubbleSort\n2 errors",
  },
  timeout: {
    profile: 'bubble',
    failAfterPoints: 8,
    errorCode: 'TIMEOUT',
    errorMessage: 'The job exceeded its total time budget of 90 s and was stopped.',
  },
};

function loadJobs() {
  try {
    return JSON.parse(localStorage.getItem(STORAGE_KEY)) || {};
  } catch {
    return {};
  }
}

function saveJobs(jobs) {
  localStorage.setItem(STORAGE_KEY, JSON.stringify(jobs));
}

function noise(n, shape) {
  const seed = Math.sin(n * 12.9898 + shape.length * 78.233) * 43758.5453;
  return 1 + ((seed - Math.floor(seed)) - 0.5) * 0.1;
}

function allPoints(profileName) {
  const profile = PROFILES[profileName];
  const points = [];
  for (const shape of SHAPES) {
    for (let n = 16; n <= 131072; n *= 2) {
      const timeMs = profile.time(n, shape) * noise(n, shape);
      points.push({ shape, n, timeMs, memoryBytes: Math.round(profile.memory(n) * noise(n * 3, shape)) });
      if (timeMs > 300) {
        break;
      }
    }
  }
  return points;
}

function stateAt(job, now = Date.now()) {
  const scenario = SCENARIOS[job.scenario];
  const elapsed = now - job.startedAt;
  const points = allPoints(scenario.profile);
  const measuringStart = QUEUED_MS + COMPILE_MS;
  const limit = scenario.errorCode ? scenario.failAfterPoints : points.length;
  const visible = points.slice(0, Math.max(0, Math.min(limit, Math.floor((elapsed - measuringStart) / STEP_MS) + 1)));
  const measuringEnd = measuringStart + limit * STEP_MS;

  let status = 'QUEUED';
  if (elapsed >= QUEUED_MS) status = 'RUNNING';
  if (scenario.errorCode && elapsed >= measuringEnd) status = 'FAILED';
  if (!scenario.errorCode && elapsed >= measuringEnd + CLASSIFY_MS) status = 'DONE';

  const base = {
    publicId: job.id,
    status,
    errorCode: null,
    errorMessage: null,
    algorithmName: null,
    category: null,
    measured: null,
    expected: null,
    optimized: null,
    confidence: null,
    uncertain: false,
    llmAvailable: false,
    verified: null,
    mismatches: [],
    hint: null,
    speedup: null,
    timeCurve: visible.map(({ shape, n, timeMs }) => ({ shape, n, value: timeMs })),
    memoryCurve: visible.map(({ shape, n, memoryBytes }) => ({ shape, n, value: memoryBytes })),
    createdAt: new Date(job.startedAt).toISOString(),
    finishedAt: null,
  };

  if (status === 'FAILED') {
    return { ...base, errorCode: scenario.errorCode, errorMessage: scenario.errorMessage, finishedAt: new Date(job.startedAt + measuringEnd).toISOString() };
  }
  if (status === 'DONE') {
    return { ...base, ...scenario.result, finishedAt: new Date(job.startedAt + measuringEnd + CLASSIFY_MS).toISOString() };
  }
  return base;
}

// ---------------------------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------------------------

const ACCESS_TTL_S = 900;
const OTP_TTL_MS = 10 * 60 * 1000;
const OTP_COOLDOWN_MS = 60 * 1000;
const OTP_MAX_ATTEMPTS = 5;
const OTP_PER_EMAIL_PER_HOUR = 5;
const USERS_KEY = 'algologs-mock-users';
// Stands in for the HttpOnly `algologs_rt` cookie (Path=/api/auth). Only the mock reads it.
const REFRESH_COOKIE_KEY = 'algologs-mock-refresh-cookie';
const REFRESH_TOKENS_KEY = 'algologs-mock-refresh-tokens';

function delay(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function randomToken() {
  const bytes = crypto.getRandomValues(new Uint8Array(24));
  return btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function readJson(key, fallback) {
  try {
    return JSON.parse(localStorage.getItem(key)) ?? fallback;
  } catch {
    return fallback;
  }
}

function writeJson(key, value) {
  localStorage.setItem(key, JSON.stringify(value));
}

function respond(status, body, headers = {}) {
  return new Response(body === undefined || body === null ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
  });
}

function error(status, code, message, extra = {}, headers = {}) {
  return respond(status, { status, error: code, message, fieldErrors: null, timestamp: new Date().toISOString(), ...extra }, headers);
}

function header(init, name) {
  const headers = new Headers(init?.headers || {});
  return headers.get(name);
}

// ---------------------------------------------------------------------------------------------
// Users and tokens
// ---------------------------------------------------------------------------------------------

const accessTokens = new Map(); // token → { userId, exp }
const otps = new Map(); // email → { code, attempts, expiresAt }
const otpSends = new Map(); // email → [timestamps]
const rateLog = new Map(); // key → [timestamps]

function users() {
  return readJson(USERS_KEY, {});
}

function findOrCreateUser(email, profile = {}) {
  const all = users();
  const key = email.toLowerCase();
  const existing = all[key];
  const id = existing?.id ?? Math.max(0, ...Object.values(all).map((u) => u.id)) + 1;
  const user = {
    id,
    email: key,
    name: profile.name ?? existing?.name ?? null,
    avatarUrl: profile.avatarUrl ?? existing?.avatarUrl ?? null,
  };
  all[key] = user;
  writeJson(USERS_KEY, all);
  return user;
}

function userById(id) {
  return Object.values(users()).find((u) => u.id === id) ?? null;
}

function issueAccessToken(user) {
  const token = `mock-at.${user.id}.${randomToken()}`;
  accessTokens.set(token, { userId: user.id, exp: Date.now() + ACCESS_TTL_S * 1000 });
  return token;
}

function issueTokens(user, family = crypto.randomUUID()) {
  const refresh = randomToken();
  const tokens = readJson(REFRESH_TOKENS_KEY, {});
  tokens[refresh] = { userId: user.id, family, revoked: false, expiresAt: Date.now() + 30 * 24 * 3600 * 1000 };
  writeJson(REFRESH_TOKENS_KEY, tokens);
  localStorage.setItem(REFRESH_COOKIE_KEY, refresh);
  return { accessToken: issueAccessToken(user), expiresIn: ACCESS_TTL_S, user };
}

function clearRefreshCookie() {
  localStorage.removeItem(REFRESH_COOKIE_KEY);
}

function revokeFamily(family) {
  const tokens = readJson(REFRESH_TOKENS_KEY, {});
  for (const value of Object.values(tokens)) {
    if (value.family === family) value.revoked = true;
  }
  writeJson(REFRESH_TOKENS_KEY, tokens);
}

/** Returns { user } for a valid bearer token, { anonymous } for none, or { invalid } → 401. */
function authenticate(init) {
  const authorization = header(init, 'Authorization');
  if (!authorization) return { anonymous: true };
  const token = authorization.replace(/^Bearer\s+/i, '');
  const entry = accessTokens.get(token);
  if (!entry || entry.exp <= Date.now()) return { invalid: true };
  const user = userById(entry.userId);
  return user ? { user } : { invalid: true };
}

function checkCsrf(init) {
  return init?.credentials === 'include' && header(init, 'X-Requested-With') === 'algologs';
}

/** Sliding-window limiter. Returns seconds to wait, or 0 when allowed (and records the hit). */
function hit(key, limit, windowMs) {
  const now = Date.now();
  const log = (rateLog.get(key) ?? []).filter((t) => now - t < windowMs);
  if (log.length >= limit) {
    rateLog.set(key, log);
    return Math.max(1, Math.ceil((log[0] + windowMs - now) / 1000));
  }
  log.push(now);
  rateLog.set(key, log);
  return 0;
}

// ---------------------------------------------------------------------------------------------
// Routes
// ---------------------------------------------------------------------------------------------

function summary(job) {
  const state = stateAt(job);
  return {
    publicId: job.id,
    algorithmName: state.algorithmName,
    category: state.category,
    measured: state.measured,
    status: state.status,
    createdAt: state.createdAt,
  };
}

async function createAnalysisRoute(init) {
  const auth = authenticate(init);
  if (auth.invalid) return error(401, 'UNAUTHORIZED', 'Invalid or expired access token.');
  const { code } = JSON.parse(init.body || '{}');
  if (!code || !code.trim()) return error(400, 'VALIDATION_FAILED', 'code must not be blank');

  const marker = /mock:([a-z-]+)/.exec(code);
  const signedIn = Boolean(auth.user);
  const retryAfter = marker?.[1] === 'rate-limit' ? 42 : hit(signedIn ? `user:${auth.user.id}` : 'client:anon', signedIn ? 20 : 3, 60_000);
  if (retryAfter) {
    return error(
      429,
      'RATE_LIMITED',
      signedIn ? 'Rate limit reached: 20 analyses per minute. Try again shortly.' : 'Rate limit reached: 3 analyses per minute for anonymous users.',
      {},
      { 'Retry-After': String(retryAfter), 'X-RateLimit-Remaining': '0' },
    );
  }

  const scenario = marker && SCENARIOS[marker[1]] ? marker[1] : 'done';
  const jobs = loadJobs();
  const id = crypto.randomUUID();
  jobs[id] = { id, scenario, startedAt: Date.now(), userId: auth.user?.id ?? null };
  saveJobs(jobs);
  return respond(202, { publicId: id, status: 'QUEUED', topic: `/topic/analyses/${id}` });
}

function otpRequestRoute(init) {
  const { email } = JSON.parse(init.body || '{}');
  if (!email || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
    return error(400, 'VALIDATION_FAILED', 'Enter a valid email address.', { fieldErrors: { email: 'must be a well-formed email address' } });
  }
  const key = email.trim().toLowerCase();
  const now = Date.now();
  const sends = (otpSends.get(key) ?? []).filter((t) => now - t < 3600_000);
  const last = sends[sends.length - 1];
  if (last && now - last < OTP_COOLDOWN_MS) {
    const wait = Math.ceil((last + OTP_COOLDOWN_MS - now) / 1000);
    return error(429, 'RATE_LIMITED', `Please wait ${wait} s before requesting another code.`, {}, { 'Retry-After': String(wait) });
  }
  if (sends.length >= OTP_PER_EMAIL_PER_HOUR) {
    const wait = Math.ceil((sends[0] + 3600_000 - now) / 1000);
    return error(429, 'RATE_LIMITED', 'Too many codes requested for this email. Try again later.', {}, { 'Retry-After': String(wait) });
  }
  sends.push(now);
  otpSends.set(key, sends);
  const code = String(crypto.getRandomValues(new Uint32Array(1))[0] % 1_000_000).padStart(6, '0');
  otps.set(key, { code, attempts: 0, expiresAt: now + OTP_TTL_MS });
  // eslint-disable-next-line no-console
  console.info(`%c[mock email] Your Algologs sign-in code for ${key}: ${code}`, 'font-weight:bold');
  return respond(202, { message: 'If the address is valid, a sign-in code is on its way.' });
}

function otpVerifyRoute(init) {
  const { email, code } = JSON.parse(init.body || '{}');
  const key = (email || '').trim().toLowerCase();
  const entry = otps.get(key);
  if (!entry || entry.expiresAt <= Date.now()) {
    otps.delete(key);
    return error(400, 'OTP_EXPIRED', 'This code has expired. Request a new one.');
  }
  if (entry.code !== code) {
    entry.attempts += 1;
    if (entry.attempts >= OTP_MAX_ATTEMPTS) {
      otps.delete(key);
      return error(400, 'OTP_TOO_MANY_ATTEMPTS', 'Too many wrong attempts. Request a new code.');
    }
    const remainingAttempts = OTP_MAX_ATTEMPTS - entry.attempts;
    return error(400, 'OTP_INVALID', `Invalid code. ${remainingAttempts} attempts remaining.`, { remainingAttempts });
  }
  otps.delete(key);
  return respond(200, issueTokens(findOrCreateUser(key)));
}

function decodeJwtPayload(token) {
  try {
    const part = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    return JSON.parse(decodeURIComponent(escape(atob(part))));
  } catch {
    return null;
  }
}

function googleRoute(init) {
  const { idToken } = JSON.parse(init.body || '{}');
  // A real GIS ID token (when VITE_GOOGLE_CLIENT_ID is set) is decoded without verification —
  // fine for a dev mock, never for the server. `mock-google:<email>` comes from the dev button.
  const mock = /^mock-google:(.+)$/.exec(idToken || '');
  const claims = mock ? { email: mock[1], email_verified: true, name: 'Ada Lovelace', picture: null } : decodeJwtPayload(idToken || '');
  if (!claims?.email || claims.email_verified === false) {
    return error(401, 'GOOGLE_TOKEN_INVALID', 'Google sign-in failed. Please try again.');
  }
  return respond(200, issueTokens(findOrCreateUser(claims.email, { name: claims.name ?? null, avatarUrl: claims.picture ?? null })));
}

function refreshRoute(init) {
  if (!checkCsrf(init)) return error(403, 'FORBIDDEN', 'Missing CSRF header or credentials.');
  const cookie = localStorage.getItem(REFRESH_COOKIE_KEY);
  const tokens = readJson(REFRESH_TOKENS_KEY, {});
  const entry = cookie ? tokens[cookie] : null;
  if (!entry || entry.expiresAt <= Date.now()) {
    clearRefreshCookie();
    return error(401, 'UNAUTHORIZED', 'No valid session.');
  }
  if (entry.revoked) {
    revokeFamily(entry.family);
    clearRefreshCookie();
    return error(401, 'UNAUTHORIZED', 'Refresh token reuse detected.');
  }
  const user = userById(entry.userId);
  if (!user) {
    clearRefreshCookie();
    return error(401, 'UNAUTHORIZED', 'No valid session.');
  }
  entry.revoked = true;
  writeJson(REFRESH_TOKENS_KEY, tokens);
  return respond(200, issueTokens(user, entry.family));
}

function logoutRoute(init) {
  if (!checkCsrf(init)) return error(403, 'FORBIDDEN', 'Missing CSRF header or credentials.');
  const cookie = localStorage.getItem(REFRESH_COOKIE_KEY);
  const entry = cookie ? readJson(REFRESH_TOKENS_KEY, {})[cookie] : null;
  if (entry) revokeFamily(entry.family);
  clearRefreshCookie();
  return respond(204, null);
}

function requireUser(init) {
  const auth = authenticate(init);
  if (!auth.user) return { response: error(401, 'UNAUTHORIZED', 'Sign in to continue.') };
  return { user: auth.user };
}

function historyRoute(init, url) {
  const { user, response } = requireUser(init);
  if (response) return response;
  const page = Math.max(0, Number(url.searchParams.get('page') ?? 0));
  const size = Math.min(100, Math.max(1, Number(url.searchParams.get('size') ?? 20)));
  const mine = Object.values(loadJobs())
    .filter((job) => job.userId === user.id)
    .sort((a, b) => b.startedAt - a.startedAt);
  const totalPages = Math.max(1, Math.ceil(mine.length / size));
  const content = mine.slice(page * size, page * size + size).map(summary);
  return respond(200, { content, page: { size, number: page, totalElements: mine.length, totalPages } });
}

function deleteRoute(init, publicId) {
  const { user, response } = requireUser(init);
  if (response) return response;
  const jobs = loadJobs();
  if (!jobs[publicId] || jobs[publicId].userId !== user.id) return error(404, 'NOT_FOUND', 'Analysis not found.');
  delete jobs[publicId];
  saveJobs(jobs);
  return respond(204, null);
}

function getAnalysisRoute(init, publicId) {
  if (authenticate(init).invalid) return error(401, 'UNAUTHORIZED', 'Invalid or expired access token.');
  const job = loadJobs()[publicId];
  if (!job) return error(404, 'NOT_FOUND', 'Analysis not found.');
  return respond(200, stateAt(job));
}

/** Drop-in replacement for `fetch` used by apiClient in mock mode. */
export async function mockFetch(input, init = {}) {
  const url = new URL(typeof input === 'string' ? input : input.url, window.location.origin);
  const method = (init.method || 'GET').toUpperCase();
  const path = url.pathname;
  await delay(path.startsWith('/api/auth') ? 350 : 150);

  let match;
  if (method === 'POST' && path === '/api/analyses') return createAnalysisRoute(init);
  if (method === 'GET' && (match = /^\/api\/analyses\/([^/]+)$/.exec(path))) return getAnalysisRoute(init, decodeURIComponent(match[1]));
  if (method === 'POST' && path === '/api/auth/otp/request') return otpRequestRoute(init);
  if (method === 'POST' && path === '/api/auth/otp/verify') return otpVerifyRoute(init);
  if (method === 'POST' && path === '/api/auth/google') return googleRoute(init);
  if (method === 'POST' && path === '/api/auth/refresh') return refreshRoute(init);
  if (method === 'POST' && path === '/api/auth/logout') return logoutRoute(init);
  if (method === 'GET' && path === '/api/me') {
    const { user, response } = requireUser(init);
    return response ?? respond(200, user);
  }
  if (method === 'GET' && path === '/api/me/analyses') return historyRoute(init, url);
  if (method === 'DELETE' && (match = /^\/api\/me\/analyses\/([^/]+)$/.exec(path))) return deleteRoute(init, decodeURIComponent(match[1]));
  return error(404, 'NOT_FOUND', 'Not found.');
}

export function subscribeToAnalysis(publicId, { onEvent, onConnect }) {
  const job = loadJobs()[publicId];
  if (!job) {
    return () => {};
  }
  let lastStatus = stateAt(job).status;
  let sentPoints = stateAt(job).timeCurve.length;
  const connectTimer = setTimeout(() => onConnect?.(), 60);
  const timer = setInterval(() => {
    const state = stateAt(job);
    const points = allPoints(SCENARIOS[job.scenario].profile);
    if (state.status !== lastStatus && state.status === 'RUNNING') {
      onEvent({ type: 'STATUS', status: 'RUNNING' });
    }
    while (sentPoints < state.timeCurve.length) {
      onEvent({ type: 'MEASUREMENT', ...points[sentPoints] });
      sentPoints += 1;
    }
    if (state.status !== lastStatus && state.status === 'DONE') {
      onEvent({ type: 'RESULT', ...state });
    }
    if (state.status !== lastStatus && state.status === 'FAILED') {
      onEvent({ type: 'ERROR', errorCode: state.errorCode, errorMessage: state.errorMessage });
    }
    lastStatus = state.status;
  }, 100);
  return () => {
    clearTimeout(connectTimer);
    clearInterval(timer);
  };
}

window.__algologsMock = {
  lastOtp: (email) => otps.get((email || '').toLowerCase())?.code ?? null,
  /** Invalidate every access token so the next API call exercises 401 → refresh → retry. */
  expireAccessTokens: () => accessTokens.clear(),
  reset: () => {
    [STORAGE_KEY, USERS_KEY, REFRESH_COOKIE_KEY, REFRESH_TOKENS_KEY].forEach((key) => localStorage.removeItem(key));
    accessTokens.clear();
    otps.clear();
    otpSends.clear();
    rateLog.clear();
  },
};
