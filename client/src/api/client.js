// REST calls (all through apiClient) and the real STOMP-over-SockJS subscription for live progress.
import { Client } from '@stomp/stompjs';
import SockJS from 'sockjs-client/dist/sockjs';
import { API_BASE_URL, ApiError, apiRequest, applyAuthResponse, clearSession } from './apiClient';

export { API_BASE_URL, ApiError };

// ---------------------------------------------------------------------------------------------
// Analyses
// ---------------------------------------------------------------------------------------------

/** POST /api/analyses → { publicId, status, topic } */
export function createAnalysis({ code, algorithmTypeHint }) {
  return apiRequest('/api/analyses', { method: 'POST', body: { code, algorithmTypeHint } });
}

/** GET /api/analyses/{publicId} → AnalysisResultDto */
export function getAnalysis(publicId) {
  return apiRequest(`/api/analyses/${encodeURIComponent(publicId)}`);
}

/**
 * Subscribe to /topic/analyses/{publicId}. Returns an unsubscribe function.
 * handlers: { onEvent(event), onConnect(), onDisconnect() }
 */
export function subscribeToAnalysis(publicId, { onEvent, onConnect, onDisconnect }) {
  const client = new Client({
    webSocketFactory: () => new SockJS(`${API_BASE_URL}/ws`),
    reconnectDelay: 3000,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    debug: () => {},
  });

  client.onConnect = () => {
    client.subscribe(`/topic/analyses/${publicId}`, (message) => {
      try {
        onEvent(JSON.parse(message.body));
      } catch {
        // Ignore malformed frames; the polling fallback will catch up.
      }
    });
    onConnect?.();
  };
  client.onWebSocketClose = () => onDisconnect?.();
  client.onStompError = () => onDisconnect?.();
  client.onWebSocketError = () => onDisconnect?.();

  client.activate();
  return () => {
    client.deactivate();
  };
}

// ---------------------------------------------------------------------------------------------
// Auth
// ---------------------------------------------------------------------------------------------

/** POST /api/auth/otp/request { email } → 202 (same body whether or not the email exists). */
export function requestOtp(email) {
  return apiRequest('/api/auth/otp/request', { method: 'POST', body: { email }, auth: false });
}

/** POST /api/auth/otp/verify { email, code } → { accessToken, expiresIn, user } */
export async function verifyOtp(email, code) {
  return applyAuthResponse(await apiRequest('/api/auth/otp/verify', { method: 'POST', body: { email, code }, auth: false }));
}

/** POST /api/auth/google { idToken } → { accessToken, expiresIn, user } */
export async function signInWithGoogle(idToken) {
  return applyAuthResponse(await apiRequest('/api/auth/google', { method: 'POST', body: { idToken }, auth: false }));
}

/** POST /api/auth/logout → 204. The local session is cleared even if the call fails. */
export async function logout() {
  try {
    await apiRequest('/api/auth/logout', { method: 'POST', csrf: true, auth: false });
  } finally {
    clearSession();
  }
}

/** GET /api/me → { id, email, name, avatarUrl } */
export function getMe() {
  return apiRequest('/api/me');
}

// ---------------------------------------------------------------------------------------------
// History
// ---------------------------------------------------------------------------------------------

function normalizeItem(item) {
  const measured = item.measured ?? {
    best: item.measuredBest ?? null,
    average: item.measuredAverage ?? null,
    worst: item.measuredWorst ?? null,
    space: item.measuredSpace ?? null,
  };
  return { ...item, publicId: item.publicId ?? item.id, measured };
}

/**
 * GET /api/me/analyses?page=&size= → { items, page, totalPages, totalElements }.
 * Accepts Spring's Page JSON ({ content, number, totalPages, totalElements }) and its DTO form
 * ({ content, page: { number, totalPages, totalElements } }).
 */
export async function listMyAnalyses({ page = 0, size = 20 } = {}) {
  const body = await apiRequest(`/api/me/analyses?page=${page}&size=${size}`);
  const meta = body?.page && typeof body.page === 'object' ? body.page : body ?? {};
  const content = Array.isArray(body) ? body : body?.content ?? body?.items ?? [];
  return {
    items: content.map(normalizeItem),
    page: meta.number ?? (typeof meta.page === 'number' ? meta.page : page),
    totalPages: meta.totalPages ?? 1,
    totalElements: meta.totalElements ?? content.length,
  };
}

/** DELETE /api/me/analyses/{publicId} → 204 */
export function deleteMyAnalysis(publicId) {
  return apiRequest(`/api/me/analyses/${encodeURIComponent(publicId)}`, { method: 'DELETE' });
}
