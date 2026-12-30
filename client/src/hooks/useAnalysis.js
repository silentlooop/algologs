import { useEffect, useReducer, useRef, useState } from 'react';
import { getAnalysis, subscribeToAnalysis } from '../api/analyses';

const TERMINAL = new Set(['DONE', 'FAILED']);
const POLL_DISCONNECTED_MS = 2500;
const POLL_CONNECTED_MS = 15000;

const initialState = {
  analysis: null,
  status: null,
  points: {},
  lastShape: null,
  lastMeasurementAt: null,
  loadError: null,
};

function pointKey(shape, n) {
  return `${shape}:${n}`;
}

function mergeCurves(points, dto) {
  const next = { ...points };
  for (const { shape, n, value } of dto.timeCurve ?? []) {
    const key = pointKey(shape, n);
    next[key] = { ...next[key], shape, n, timeMs: value };
  }
  for (const { shape, n, value } of dto.memoryCurve ?? []) {
    const key = pointKey(shape, n);
    next[key] = { ...next[key], shape, n, memoryBytes: value };
  }
  return next;
}

function reducer(state, action) {
  switch (action.type) {
    case 'SNAPSHOT': {
      const dto = action.dto;
      // Never let a late, stale snapshot overwrite a terminal result.
      if (TERMINAL.has(state.status) && !TERMINAL.has(dto.status)) {
        return state;
      }
      const lastCurvePoint = dto.timeCurve?.[dto.timeCurve.length - 1];
      return {
        ...state,
        analysis: dto,
        status: dto.status,
        points: mergeCurves(state.points, dto),
        lastShape: state.lastShape ?? lastCurvePoint?.shape ?? null,
        loadError: null,
      };
    }
    case 'STATUS':
      // Terminal states are only applied from RESULT / ERROR / snapshots, which carry the data the
      // page needs; a bare terminal STATUS must not end the job without it.
      if (TERMINAL.has(state.status) || TERMINAL.has(action.status)) {
        return state;
      }
      return { ...state, status: action.status };
    case 'MEASUREMENT': {
      const { shape, n, timeMs, memoryBytes } = action.point;
      return {
        ...state,
        status: TERMINAL.has(state.status) ? state.status : 'RUNNING',
        points: { ...state.points, [pointKey(shape, n)]: { shape, n, timeMs, memoryBytes } },
        lastShape: shape,
        lastMeasurementAt: Date.now(),
      };
    }
    case 'ERROR':
      return {
        ...state,
        status: 'FAILED',
        analysis: { ...state.analysis, status: 'FAILED', errorCode: action.errorCode, errorMessage: action.errorMessage },
      };
    case 'LOAD_ERROR':
      return { ...state, loadError: action.error };
    default:
      return state;
  }
}

/** Events may carry their data at the top level or nested; accept both. */
function eventPayload(event) {
  return event.payload ?? event.data ?? event.result ?? event;
}

/**
 * Loads an analysis by id and keeps it live: subscribes to the STOMP topic, fetches once on
 * connect (in case events were missed), and polls while the socket is down.
 */
export default function useAnalysis(publicId) {
  const [state, dispatch] = useReducer(reducer, initialState);
  const [connected, setConnected] = useState(false);
  const unsubscribeRef = useRef(null);
  const isTerminal = TERMINAL.has(state.status);
  const notFound = state.loadError?.status === 404;

  // Initial fetch + socket subscription.
  useEffect(() => {
    let active = true;
    const fetchSnapshot = () =>
      getAnalysis(publicId)
        .then((dto) => active && dto && dispatch({ type: 'SNAPSHOT', dto }))
        .catch((error) => active && dispatch({ type: 'LOAD_ERROR', error }));

    fetchSnapshot();
    const unsubscribe = subscribeToAnalysis(publicId, {
      onConnect: () => {
        if (!active) return;
        setConnected(true);
        fetchSnapshot();
      },
      onDisconnect: () => active && setConnected(false),
      onEvent: (event) => {
        if (!active) return;
        const payload = eventPayload(event);
        switch (event.type) {
          case 'STATUS':
            dispatch({ type: 'STATUS', status: payload.status });
            if (TERMINAL.has(payload.status)) {
              fetchSnapshot();
            }
            break;
          case 'MEASUREMENT':
            dispatch({ type: 'MEASUREMENT', point: payload });
            break;
          case 'RESULT':
            dispatch({ type: 'SNAPSHOT', dto: payload });
            break;
          case 'ERROR':
            dispatch({ type: 'ERROR', errorCode: payload.errorCode, errorMessage: payload.errorMessage });
            break;
          default:
            break;
        }
      },
    });

    unsubscribeRef.current = unsubscribe;

    return () => {
      active = false;
      setConnected(false);
      unsubscribe();
    };
  }, [publicId]);

  // Once the job is finished there is nothing more to listen for.
  useEffect(() => {
    if (isTerminal) {
      unsubscribeRef.current?.();
    }
  }, [isTerminal]);

  // Polling fallback while the job is still in progress.
  useEffect(() => {
    if (isTerminal || notFound) {
      return undefined;
    }
    let active = true;
    const timer = setInterval(
      () => {
        getAnalysis(publicId)
          .then((dto) => active && dto && dispatch({ type: 'SNAPSHOT', dto }))
          .catch(() => {
            // Transient failure; keep polling.
          });
      },
      connected ? POLL_CONNECTED_MS : POLL_DISCONNECTED_MS,
    );
    return () => {
      active = false;
      clearInterval(timer);
    };
  }, [publicId, isTerminal, notFound, connected]);

  return { ...state, connected, isTerminal };
}
