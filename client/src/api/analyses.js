// Entry point used by the app. In `vite dev` with VITE_MOCK_API=true the calls are routed to an
// in-browser fake backend; in production builds `import.meta.env.DEV` is statically false, so the
// mock module is never imported or bundled.
import * as realBackend from './client';

export { ApiError } from './client';

const useMock = import.meta.env.DEV && import.meta.env.VITE_MOCK_API === 'true';

let backendPromise = null;
function backend() {
  if (!backendPromise) {
    backendPromise = useMock ? import('./dev/mockBackend.js') : Promise.resolve(realBackend);
  }
  return backendPromise;
}

/** Maps the "Algorithm type" dropdown value to the API hint (null for Auto-detect). */
export function toAlgorithmTypeHint(selectedType) {
  return !selectedType || selectedType === 'Auto-detect' ? null : selectedType;
}

export async function createAnalysis(payload) {
  return (await backend()).createAnalysis(payload);
}

export async function getAnalysis(jobId) {
  return (await backend()).getAnalysis(jobId);
}

/** Returns a synchronous unsubscribe function. */
export function subscribeToAnalysis(jobId, handlers) {
  let unsubscribe = null;
  let cancelled = false;
  backend().then((b) => {
    if (!cancelled) {
      unsubscribe = b.subscribeToAnalysis(jobId, handlers);
    }
  });
  return () => {
    cancelled = true;
    unsubscribe?.();
  };
}
