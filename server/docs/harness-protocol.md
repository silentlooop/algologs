# Harness protocol

The harness (`com.algologs.harness`) is plain Java with no Spring or third-party code. It runs in a
**child JVM** next to the user's compiled class, measures `solve`, and streams results to stdout as
NDJSON. This document is the contract between the harness and the Runner (`CodeRunner`).

## Files

| Class | Role |
| --- | --- |
| `Harness` | Entry point (`main`), reflection, size ladder, timing, memory, NDJSON output |
| `InputGenerator` (+ nested `InputGenerator.Kind`) | Supported parameter types, input generation per shape, scalar rule, deep copies |
| `Shape` | `SORTED`, `RANDOM`, `REVERSED` |

`Harness.CLASS_FILES` lists every compiled class file of the package:
`Harness.class`, `InputGenerator.class`, `InputGenerator$Kind.class`, `Shape.class`.
A unit test fails if this list ever stops matching the compiled output.

## Launching

1. Compile the user's class into `<tempDir>` (default package, e.g. `<tempDir>/BubbleSort.class`).
2. Copy each entry of `Harness.CLASS_FILES` from the server's classpath
   (`Harness.class.getResourceAsStream(name)`) to `<tempDir>/com/algologs/harness/<name>`.
   Alternatively, copy the four `.java` sources and compile them with `javac -d <tempDir>`.
3. Start the child JVM:

```
java -Xmx256m -Xss16m -XX:+UseSerialGC -cp <tempDir> com.algologs.harness.Harness <ClassName> '<configJson>'
```

`Harness.MAIN_CLASS` holds the main class name. The config argument is optional; when it's missing
or blank, `{}` is used. Pass it as a single argv element (`ProcessBuilder` does this; there's no
shell quoting to worry about).

## Config JSON

A JSON object. Every key is optional; unknown keys are ignored.

| Key | Default | Meaning |
| --- | --- | --- |
| `seed` | `42` | Random seed. Use one fixed seed per job (for example the job id) so results are reproducible. Inputs depend only on `(seed, n, parameter index)`. |
| `minN` | `16` | First size of the ladder. |
| `maxN` | `131072` | Largest size. Sizes double from `minN` up to `maxN`. |
| `maxMedianMs` | `300` | Stop the ladder for a shape once a size's median time exceeds this value. |
| `budgetMs` | `75000` | Measurement budget for the whole run. At the start of each shape, that shape gets `remaining / shapesLeft`, so unused time carries over to later shapes. Keep this below the Runner's hard-kill budget (90 s), leaving room for JVM startup and compilation. |
| `warmupRuns` | `3` | Untimed calls per size (JIT warm-up). |
| `timedRuns` | `5` | Timed runs per size. The reported value is their median. |
| `minBatchMs` | `2` | Auto-batching target: a call shorter than this is repeated `k` times per timed run until one run takes at least this long. |
| `maxBatch` | `1000000` | Upper bound for `k`. |
| `maxCopyBytesPerRun` | `67108864` | Upper bound on the bytes of fresh input copies per timed run; this also caps `k` (see below). |
| `poolBytes` | `16777216` | Copies are pre-generated in pools of at most this many bytes. |
| `jitWarmupMs` | `100` | Before each shape's first size, `solve` is called repeatedly at `minN` for up to this long (nothing is emitted). This removes JIT noise from the smallest sizes. Set to `0` to disable. |
| `stuckGraceMs` | `2000` | When one call is still running this long after its shape's deadline, the watchdog gives up on it (see `BUDGET` below). |

Example: `{"seed":17}`.

An invalid config (bad JSON, wrong types, `minN < 1`, `maxN < minN`, `timedRuns < 1`, …) produces a
`HARNESS_ERROR`.

## Supported parameter types

`int[]`, `long[]`, `double[]`, `char[]`, `String`, `String[]`, `int[][]`, `char[][]`,
`List<Integer>`, `ArrayList<Integer>`, `LinkedList<Integer>`, `List<String>`, `Set<Integer>`,
`HashSet<Integer>`, `TreeSet<Integer>`, `Map<Integer,Integer>`, `HashMap<Integer,Integer>`,
`TreeMap<Integer,Integer>`, `Queue<Integer>`, `Deque<Integer>`, `ArrayDeque<Integer>`,
`Stack<Integer>`, `PriorityQueue<Integer>`, `List<List<Integer>>` (graph), and the scalars `int`,
`long`, `boolean`, `char`, `double`.

Generation rules for size `n`:

- Numbers are in `[0, 10·n)`. Chars and strings are lowercase `a–z`. `String[]` and `List<String>`
  hold `n` words of length 8.
- `SORTED` and `REVERSED` are the `RANDOM` values sorted ascending or descending, so all three
  shapes contain the same values. Stacks are pushed in shape order (the top is the last element);
  queues and deques are filled head to tail.
- `int[][]` and `char[][]` are `round(√n) × round(√n)` random grids.
- Sets hold `n` distinct ints. Maps hold `n` entries with distinct keys.
- `List<List<Integer>>` is an undirected, connected adjacency list with `n` nodes and `2n` edges: a
  random spanning tree plus `n + 1` random edges, with no self loops.
- Interface types get these implementations: `List` → `ArrayList`, `Set` → `HashSet`, `Map` →
  `HashMap`, `Queue`/`Deque` → `ArrayDeque`.
- **Scalar rule:** if every parameter is a scalar, the first `int`/`long` receives `n`. Otherwise
  every `int`/`long` is random in `[0, n)` (for example a search target). `boolean`, `char` and
  `double` are always random (`double` is in `[0, 1)`).
- **Shapes:** if any parameter is ordered (arrays, `String`, `String[]`, lists other than the graph,
  queues, deques and stacks), all three shapes are measured. Otherwise only `RANDOM` is measured,
  and the `START` line says so; the Runner should then use `RANDOM` for best, average and worst.

## Measurement procedure (per shape, per size)

1. Generate the input once (`seed`, `n`, shape).
2. `warmupRuns` untimed calls, each on a fresh copy.
3. Auto-batching: if one call takes less than `minBatchMs`, find `k` so that one batch of `k` calls
   takes at least `minBatchMs`. `k` is capped at `maxBatch` and at `maxCopyBytesPerRun / bytesPerCopy`.
   Because of this cap, very fast calls on large inputs may use a batch shorter than 2 ms.
4. `System.gc()`, then `timedRuns` runs of `k` calls each. Every call gets its **own fresh copy**
   (and, for instance methods, a fresh receiver from the no-arg constructor). Copies are created
   before each timed segment, so copying is never timed. `time = batchNanos / k`.
5. Memory: `ThreadMXBean.getThreadAllocatedBytes(workerThreadId)` before and after each batch,
   divided by `k`. The baseline (median allocation of invoking an empty method by reflection) is
   subtracted, and the result is clamped to `≥ 0`. Input generation and copying are excluded.
6. Report the medians. Stop the shape when the median exceeds `maxMedianMs`, the shape budget is
   used up (including a prediction that the next size won't fit), or `n` passes `maxN`.

Note: `getThreadAllocatedBytes` counts **all bytes allocated** during the call, not peak live
memory. Code that allocates temporary arrays at each recursion level (for example a merge sort that
allocates a new buffer per merge) reports about `n log n` bytes in total.

User code's `System.out` and `System.err` are redirected to a null stream while it runs, so user
prints can't corrupt the NDJSON. If the watchdog abandons a stuck call, the streams stay redirected until the JVM
exits, so a call that keeps printing can never write after `DONE`. stderr from the child should still be drained or discarded.

## NDJSON output

One JSON object per line on stdout, UTF-8, each ending with `\n`. Lines are flushed as soon as they
are written. Read the stream line by line while the child runs. The `type` field tells the lines
apart.

### `START`: once, first line, after `solve` was found and every parameter type is supported

```json
{"type":"START","className":"BubbleSort","static":true,"parameterTypes":["int[]"],"shapes":["SORTED","RANDOM","REVERSED"],"seed":42,"minN":16,"maxN":131072}
```

`parameterTypes` uses the canonical names from the table above (useful for
`analysis.parameter_types` and the LLM prompt). `shapes` lists the shapes that will be measured, in
order.

### `MEASUREMENT`: one per measured size, as soon as that size finishes

```json
{"type":"MEASUREMENT","shape":"RANDOM","n":1024,"timeMs":0.567,"memoryBytes":0,"batch":4}
```

| Field | Meaning |
| --- | --- |
| `shape` | `SORTED`, `RANDOM` or `REVERSED` |
| `n` | Ladder size (for grids, the total cell count is about `n`) |
| `timeMs` | Median time per call in milliseconds (a double, possibly in exponent form such as `1.2E-4`) |
| `memoryBytes` | Median bytes allocated per call, minus the baseline (an integer) |
| `batch` | Calls per timed run (`k`), for diagnostics |

Measurements for one shape arrive with `n` increasing. Shapes are measured one after another, in
the order of `START.shapes`.

### `SHAPE_DONE`: once per shape, after its last measurement

```json
{"type":"SHAPE_DONE","shape":"RANDOM","sizes":12,"lastN":32768,"reason":"TIME_LIMIT"}
```

| `reason` | Meaning |
| --- | --- |
| `MAX_N` | Every size up to `maxN` was measured. |
| `TIME_LIMIT` | The median at `lastN` exceeded `maxMedianMs`. |
| `BUDGET` | The shape's time budget ran out, or a single call never returned (the watchdog gave up on it). |
| `SKIPPED` | Not measured, because an earlier shape had a call that never returned. `sizes` is `0`. |

`sizes < 5` means the shape is too slow to classify ("≥ O(n³) or exponential").

### `DONE`: last line of a successful run

```json
{"type":"DONE"}
```

Nothing follows it. Exit code `0`.

### `ERROR`: last line of a failed run (no `DONE` follows)

All errors have `errorCode` and a human-readable `message` that can be stored directly as
`analysis.error_message`.

| `errorCode` | When | Extra fields | Exit code |
| --- | --- | --- | --- |
| `NO_SOLVE_METHOD` | The class declares no method named `solve` | — | 1 |
| `MULTIPLE_SOLVE_METHODS` | More than one `solve` (overloads) | — | 1 |
| `UNSUPPORTED_PARAMETER_TYPE` | A parameter type is not in the supported list | `parameterType` (e.g. `"Integer[]"`), `parameterIndex` (0-based) | 1 |
| `RUNTIME_EXCEPTION` | User code threw, including `Error`s such as `StackOverflowError`/`OutOfMemoryError` and static initializer failures | `exceptionClass`, `exceptionMessage` (may be `null`), `n`, `shape` | 1 |
| `RUNTIME_EXCEPTION` | Instance `solve` without a no-arg constructor, or on an abstract class | `exceptionClass` = `java.lang.NoSuchMethodException`, no `n` | 1 |
| `HARNESS_ERROR` | Internal problem: class not found, bad config, unexpected failure. Map it to a generic failure; it is not the user's fault. | — | 2 |

```json
{"type":"ERROR","errorCode":"RUNTIME_EXCEPTION","message":"java.lang.ArrayIndexOutOfBoundsException: Index 16 out of bounds for length 16 (input size n = 16, shape SORTED)","exceptionClass":"java.lang.ArrayIndexOutOfBoundsException","exceptionMessage":"Index 16 out of bounds for length 16","n":16,"shape":"SORTED"}
{"type":"ERROR","errorCode":"UNSUPPORTED_PARAMETER_TYPE","message":"Unsupported parameter type Integer[] (parameter 2 of solve).","parameterType":"Integer[]","parameterIndex":1}
```

Contract errors (`NO_SOLVE_METHOD`, `MULTIPLE_SOLVE_METHODS`, `UNSUPPORTED_PARAMETER_TYPE`) are
reported **before** `START`, so the error is the only line. A `RUNTIME_EXCEPTION` may follow some
`MEASUREMENT` lines; those are valid but the job is `FAILED`.

### Runner checklist

- Stream stdout line by line; save and publish each `MEASUREMENT` immediately.
- Final state: last line `DONE` → classify. Last line `ERROR` → `FAILED` with `errorCode`/`message`.
- The process ended without `DONE`/`ERROR` (killed, crashed, or the hard budget was exceeded) →
  `TIMEOUT` if the Runner killed it on budget, otherwise a generic failure.
- Always hard-kill the child on the job budget. The harness's own `budgetMs` and watchdog keep it
  within budget in normal cases, but the parent's kill is the real guarantee.
