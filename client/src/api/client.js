// Real backend client: REST for submit / fetch, STOMP over SockJS for live progress.
import { Client } from '@stomp/stompjs';
import SockJS from 'sockjs-client/dist/sockjs';

export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || '').replace(/\/+$/, '');

export class ApiError extends Error {
  constructor(message, status, body) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.body = body;
  }
}

async function request(path, options = {}) {
  let response;
  try {
    response = await fetch(`${API_BASE_URL}${path}`, {
      ...options,
      headers: { Accept: 'application/json', ...(options.body ? { 'Content-Type': 'application/json' } : {}), ...options.headers },
    });
  } catch {
    throw new ApiError('Could not reach the analysis server. Check your connection and try again.', 0, null);
  }

  const text = await response.text();
  let body = null;
  if (text) {
    try {
      body = JSON.parse(text);
    } catch {
      body = null;
    }
  }

  if (!response.ok) {
    throw new ApiError(describeHttpError(response.status, body), response.status, body);
  }
  return body;
}

function describeHttpError(status, body) {
  const serverMessage = body?.message || body?.errorMessage || body?.error;
  if (status === 429) {
    return serverMessage || 'You have hit the analysis rate limit (5 per minute, 50 per day). Please wait a moment and try again.';
  }
  if (status === 503) {
    return serverMessage || 'The analysis queue is full right now. Please try again in a minute.';
  }
  if (status === 404) {
    return serverMessage || 'Analysis not found.';
  }
  if (status === 400 || status === 413) {
    return serverMessage || 'The submitted code was rejected. Make sure it is not empty and under 20 KB.';
  }
  return serverMessage || `The server responded with an error (${status}).`;
}

/** POST /api/analyses → { jobId, status, topic } */
export function createAnalysis({ code, algorithmTypeHint }) {
  return request('/api/analyses', {
    method: 'POST',
    body: JSON.stringify({ code, algorithmTypeHint }),
  });
}

/** GET /api/analyses/{id} → AnalysisResultDto */
export function getAnalysis(jobId) {
  return request(`/api/analyses/${encodeURIComponent(jobId)}`);
}

/**
 * Subscribe to /topic/analyses/{id}. Returns an unsubscribe function.
 * handlers: { onEvent(event), onConnect(), onDisconnect() }
 */
export function subscribeToAnalysis(jobId, { onEvent, onConnect, onDisconnect }) {
  const client = new Client({
    webSocketFactory: () => new SockJS(`${API_BASE_URL}/ws`),
    reconnectDelay: 3000,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    debug: () => {},
  });

  client.onConnect = () => {
    client.subscribe(`/topic/analyses/${jobId}`, (message) => {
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
