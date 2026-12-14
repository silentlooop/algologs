// Helpers for displaying complexity classes and building growth curves.
// The API may send either enum names (O_N2) or display strings (O(n²)); both are accepted.

const ENUM_TO_DISPLAY = {
  O_1: 'O(1)',
  O_LOG_N: 'O(log n)',
  O_N: 'O(n)',
  O_N_LOG_N: 'O(n log n)',
  O_N2: 'O(n²)',
  O_N3: 'O(n³)',
  O_2N: 'O(2ⁿ)',
};

// Normalised display string → growth function f(n).
const GROWTH = {
  'O(1)': () => 1,
  'O(log n)': (n) => Math.log2(Math.max(n, 2)),
  'O(n)': (n) => n,
  'O(n log n)': (n) => n * Math.log2(Math.max(n, 2)),
  'O(n²)': (n) => n * n,
  'O(n³)': (n) => n * n * n,
  'O(2ⁿ)': (n) => 2 ** Math.min(n, 1000),
};

export function formatComplexity(value) {
  if (value === null || value === undefined || value === '') {
    return null;
  }
  const raw = String(value).trim();
  if (ENUM_TO_DISPLAY[raw]) {
    return ENUM_TO_DISPLAY[raw];
  }
  // Normalise ASCII variants such as O(n^2), O(nlogn), O(2^n).
  const compact = raw.replace(/\s+/g, '').toLowerCase();
  const ascii = {
    'o(1)': 'O(1)',
    'o(logn)': 'O(log n)',
    'o(n)': 'O(n)',
    'o(nlogn)': 'O(n log n)',
    'o(n^2)': 'O(n²)',
    'o(n²)': 'O(n²)',
    'o(n^3)': 'O(n³)',
    'o(n³)': 'O(n³)',
    'o(2^n)': 'O(2ⁿ)',
    'o(2ⁿ)': 'O(2ⁿ)',
  };
  return ascii[compact] ?? raw;
}

export function growthFunction(value) {
  const display = formatComplexity(value);
  return display ? GROWTH[display] ?? null : null;
}

/** True when the value is one of the known Big-O classes (not e.g. the "too slow" message). */
export function isKnownClass(value) {
  return Boolean(growthFunction(value));
}

const CATEGORY_LABELS = {
  SORTING: 'Sorting',
  SEARCHING: 'Searching',
  GRAPH: 'Graph',
  TREE: 'Tree',
  DYNAMIC_PROGRAMMING: 'Dynamic Programming',
  GREEDY: 'Greedy',
  STRING: 'String',
  MATH: 'Math',
  RECURSION_BACKTRACKING: 'Recursion / Backtracking',
  DATA_STRUCTURE: 'Data Structure',
  OTHER: 'Other',
};

export function formatCategory(category) {
  if (!category) {
    return null;
  }
  return CATEGORY_LABELS[category] ?? String(category);
}

/** e.g. "Measured best case O(n²) differs from expected O(n)." */
export function formatMismatch(mismatch) {
  const subject = mismatch.case === 'space' ? 'Measured space' : `Measured ${mismatch.case} case`;
  return `${subject} ${formatComplexity(mismatch.measured)} differs from expected ${formatComplexity(mismatch.expected)}.`;
}

export function formatBytes(bytes) {
  if (bytes === null || bytes === undefined || Number.isNaN(bytes)) {
    return '—';
  }
  const abs = Math.abs(bytes);
  if (abs < 1024) {
    return `${Math.round(bytes)} B`;
  }
  if (abs < 1024 * 1024) {
    return `${trim(bytes / 1024)} KB`;
  }
  if (abs < 1024 * 1024 * 1024) {
    return `${trim(bytes / (1024 * 1024))} MB`;
  }
  return `${trim(bytes / (1024 * 1024 * 1024))} GB`;
}

export function formatMs(ms) {
  if (ms === null || ms === undefined || Number.isNaN(ms)) {
    return '—';
  }
  if (ms === 0) {
    return '0 ms';
  }
  if (Math.abs(ms) < 1) {
    return `${trim(ms * 1000)} µs`;
  }
  if (Math.abs(ms) < 1000) {
    return `${trim(ms)} ms`;
  }
  return `${trim(ms / 1000)} s`;
}

export function formatN(n) {
  return Number(n).toLocaleString('en-US');
}

export function formatSpeedup(factor) {
  if (factor === null || factor === undefined || !Number.isFinite(factor)) {
    return null;
  }
  if (factor >= 10) {
    return `~${Math.round(factor).toLocaleString('en-US')}×`;
  }
  return `~${factor.toFixed(1)}×`;
}

function trim(value) {
  if (Math.abs(value) >= 100) {
    return Math.round(value).toLocaleString('en-US');
  }
  if (Math.abs(value) >= 10) {
    return value.toFixed(1).replace(/\.0$/, '');
  }
  return value.toFixed(2).replace(/\.?0+$/, '');
}

export const ERROR_MESSAGES = {
  NO_PUBLIC_CLASS: {
    title: 'No public class found',
    body: 'Wrap your code in a public class, for example `public class Solution { ... }`.',
  },
  NO_SOLVE_METHOD: {
    title: 'No method named solve',
    body: 'Algologs benchmarks the method named `solve`. Rename your entry method to `solve`; helpers can keep any name.',
  },
  MULTIPLE_SOLVE_METHODS: {
    title: 'More than one solve method',
    body: 'Overloads are not supported. Keep exactly one method named `solve` and rename the others.',
  },
  UNSUPPORTED_PARAMETER_TYPE: {
    title: 'Unsupported parameter type',
    body: 'One of the parameters of `solve` is a type we cannot generate inputs for yet. Try arrays, strings, lists, sets, maps or scalar numbers.',
  },
  COMPILE_ERROR: {
    title: 'Your code did not compile',
    body: 'Fix the errors reported by javac below and try again.',
  },
  RUNTIME_EXCEPTION: {
    title: 'Your code threw an exception',
    body: 'The `solve` method crashed while we were measuring it.',
  },
  TIMEOUT: {
    title: 'The analysis ran out of time',
    body: 'Measuring your code took longer than the total time budget, so it was stopped. Check for infinite loops or very slow growth.',
  },
  FORBIDDEN_API: {
    title: 'Blocked API used',
    body: 'For safety, code that touches files, the network, processes, threads or reflection cannot be run.',
  },
};

export const GENERIC_ERROR = {
  title: 'Something went wrong',
  body: 'The analysis could not be completed. Please try again in a moment.',
};
