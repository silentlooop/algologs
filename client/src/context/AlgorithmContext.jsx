import { createContext, useContext, useMemo, useState } from 'react';

const AlgorithmContext = createContext(null);

const defaultAnalysisResults = {
  algorithmName: 'Bubble Sort',
  algorithmType: 'Sorting',
  timeComplexity: { worst: 'O(n²)', average: 'O(n²)', best: 'O(n)' },
  spaceComplexity: { overall: 'O(1)', nestedLoops: 2, recursive: false },
  suggestions: [{ text: 'Replace Bubble Sort with Merge Sort.', speedup: '14x' }],
  graphData: [
    { n: 0, current: 0, optimized: 0 },
    { n: 10, current: 100, optimized: 33 },
    { n: 20, current: 400, optimized: 86 },
    { n: 40, current: 1600, optimized: 212 },
    { n: 60, current: 3600, optimized: 354 },
    { n: 80, current: 6400, optimized: 507 },
    { n: 100, current: 10000, optimized: 664 },
  ],
  spaceData: [
    { name: 'Stack', value: 10 },
    { name: 'Heap', value: 22 },
    { name: 'Auxiliary', value: 6 },
  ],
};

export function AlgorithmProvider({ children }) {
  const [submittedCode, setSubmittedCode] = useState('');
  const [algorithmType, setAlgorithmType] = useState('Auto-detect');
  const [analysisResults, setAnalysisResults] = useState(defaultAnalysisResults);

  const value = useMemo(
    () => ({
      submittedCode,
      setSubmittedCode,
      algorithmType,
      setAlgorithmType,
      analysisResults,
      setAnalysisResults,
    }),
    [submittedCode, algorithmType, analysisResults],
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

export { defaultAnalysisResults };
