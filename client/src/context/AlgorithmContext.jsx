import { createContext, useContext, useEffect, useMemo, useState } from 'react';

const AlgorithmContext = createContext(null);
const STORAGE_KEY = 'algologs-editor';

function loadStored() {
  try {
    return JSON.parse(sessionStorage.getItem(STORAGE_KEY)) || {};
  } catch {
    return {};
  }
}

// Holds the code and algorithm type the user last submitted so "Back to editor" can restore them.
// Mirrored to sessionStorage so it survives a refresh of the results page.
export function AlgorithmProvider({ children }) {
  const [stored] = useState(loadStored);
  const [submittedCode, setSubmittedCode] = useState(stored.submittedCode || '');
  const [algorithmType, setAlgorithmType] = useState(stored.algorithmType || 'Auto-detect');

  useEffect(() => {
    try {
      sessionStorage.setItem(STORAGE_KEY, JSON.stringify({ submittedCode, algorithmType }));
    } catch {
      // Storage unavailable (private mode); context alone still works.
    }
  }, [submittedCode, algorithmType]);

  const value = useMemo(
    () => ({ submittedCode, setSubmittedCode, algorithmType, setAlgorithmType }),
    [submittedCode, algorithmType],
  );

  return <AlgorithmContext.Provider value={value}>{children}</AlgorithmContext.Provider>;
}

export function useAlgorithm() {
  const context = useContext(AlgorithmContext);

  if (!context) {
    throw new Error('useAlgorithm must be used within AlgorithmProvider');
  }

  return context;
}
