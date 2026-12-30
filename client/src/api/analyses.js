// Entry point used by the app. REST calls always go through apiClient (which, in `vite dev` with
// VITE_MOCK_API=true, answers them from an in-browser fake backend). The live-progress subscription
// is the only thing that is swapped wholesale. In production builds `USE_MOCK_API` is statically
// false, so the mock module is never imported or bundled.
import * as realBackend from './client';
import { USE_MOCK_API } from './apiClient';

export { ApiError, createAnalysis, getAnalysis, listMyAnalyses, deleteMyAnalysis } from './client';

let subscriberPromise = null;
function subscriber() {
  if (!subscriberPromise) {
    subscriberPromise = USE_MOCK_API ? import('./dev/mockBackend.js') : Promise.resolve(realBackend);
  }
  return subscriberPromise;
}

/** Maps the "Algorithm type" dropdown value to the API hint (null for Auto-detect). */
export function toAlgorithmTypeHint(selectedType) {
  return !selectedType || selectedType === 'Auto-detect' ? null : selectedType;
}

/** Subscribe to /topic/analyses/{publicId}. Returns a synchronous unsubscribe function. */
export function subscribeToAnalysis(publicId, handlers) {
  let unsubscribe = null;
  let cancelled = false;
  subscriber().then((b) => {
    if (!cancelled) {
      unsubscribe = b.subscribeToAnalysis(publicId, handlers);
    }
  });
  return () => {
    cancelled = true;
    unsubscribe?.();
  };
}
