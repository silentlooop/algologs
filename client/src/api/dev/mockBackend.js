// DEV ONLY — an in-browser fake of the Algologs backend, used when running `vite` with
// VITE_MOCK_API=true. It is imported dynamically behind `import.meta.env.DEV`, so it is never
// part of a production build.
//
// It follows the documented API contract (POST /api/analyses, GET /api/analyses/{id}, STOMP
// ProgressEvents STATUS / MEASUREMENT / RESULT / ERROR). A job's state is a pure function of its
// scenario and start time, so refreshing /results/:jobId resumes where it was.
//
// Pick a scenario by putting a marker comment in the submitted code:
//   // mock:compile-error   → FAILED with COMPILE_ERROR
//   // mock:timeout         → some measurements, then FAILED with TIMEOUT
//   // mock:llm-unavailable → merge sort result with llmAvailable: false
//   // mock:mismatch        → quick sort result where the LLM disagrees with the measurement
//   (anything else)         → bubble sort result, verified

import { ApiError } from '../client';

const STORAGE_KEY = 'algologs-mock-jobs';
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
    return JSON.parse(sessionStorage.getItem(STORAGE_KEY)) || {};
  } catch {
    return {};
  }
}

function saveJobs(jobs) {
  sessionStorage.setItem(STORAGE_KEY, JSON.stringify(jobs));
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
    jobId: job.id,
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

function delay(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

export async function createAnalysis({ code }) {
  await delay(250);
  const marker = /mock:([a-z-]+)/.exec(code || '');
  const scenario = marker && SCENARIOS[marker[1]] ? marker[1] : 'done';
  const jobs = loadJobs();
  const id = Math.max(1000, ...Object.keys(jobs).map(Number)) + 1;
  jobs[id] = { id, scenario, startedAt: Date.now() };
  saveJobs(jobs);
  return { jobId: id, status: 'QUEUED', topic: `/topic/analyses/${id}` };
}

export async function getAnalysis(jobId) {
  await delay(150);
  const job = loadJobs()[jobId];
  if (!job) {
    throw new ApiError('Analysis not found.', 404, null);
  }
  return stateAt(job);
}

export function subscribeToAnalysis(jobId, { onEvent, onConnect }) {
  const job = loadJobs()[jobId];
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
