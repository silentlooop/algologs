#!/usr/bin/env bash
# End-to-end check against a running stack (`docker compose up --build`).
#
# Submits the four reference examples in scripts/examples/ through the real API
# (POST /api/analyses, then polls GET /api/analyses/{publicId}), checks the results and prints
# a summary table plus the raw time/memory curves.
#
#   BASE_URL        API base URL (default http://localhost:8080)
#   GEMINI_API_KEY  if empty, every result must have llmAvailable=false
#   E2E_TIMEOUT     seconds to wait for all jobs to finish (default 600)
#   E2E_OUT         optional file to write the results JSON to
#
# Requires bash (3.2+), curl and jq. Exit code 0 only if every check passes.
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
E2E_TIMEOUT="${E2E_TIMEOUT:-600}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
EXAMPLES="$HERE/examples"

failures=0
deviations=""
fail() { echo "  FAIL: $*"; failures=$((failures + 1)); }
pass() { echo "  ok:   $*"; }

# ---------------------------------------------------------------- wait for the API
echo "Waiting for $BASE_URL/api/health ..."
for i in $(seq 1 90); do
  if health="$(curl -fsS "$BASE_URL/api/health" 2>/dev/null)"; then
    echo "  health: $health"
    break
  fi
  if [ "$i" = 90 ]; then
    echo "API did not become healthy in time" >&2
    exit 1
  fi
  sleep 2
done
if [ "$(jq -r .queueLength <<<"$health")" = "-1" ]; then
  echo "API is up but cannot reach Redis (queueLength = -1)" >&2
  exit 1
fi

# ---------------------------------------------------------------- submit
NAMES=(BubbleSort MergeSort BinarySearch InfiniteLoop)
HINTS=(Sorting Sorting Searching null)
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
job() { cat "$WORK/$1.id"; }

for idx in "${!NAMES[@]}"; do
  name="${NAMES[$idx]}"
  hint="${HINTS[$idx]}"
  body="$(jq -n --rawfile code "$EXAMPLES/$name.java" --arg hint "$hint" \
    '{code: $code, algorithmTypeHint: (if $hint == "null" then null else $hint end)}')"
  response="$(curl -sS -w '\n%{http_code}' -X POST "$BASE_URL/api/analyses" \
    -H 'Content-Type: application/json' -H 'Origin: http://localhost:5173' -d "$body")"
  status="$(tail -n1 <<<"$response")"
  json="$(sed '$d' <<<"$response")"
  if [ "$status" != 202 ]; then
    echo "POST $name returned HTTP $status: $json" >&2
    exit 1
  fi
  jq -r .publicId <<<"$json" >"$WORK/$name.id"
  topic="$(jq -r .topic <<<"$json")"
  echo "Submitted $name -> job $(job "$name") ($(jq -r .status <<<"$json"), topic $topic)"
  [ "$topic" = "/topic/analyses/$(job "$name")" ] || fail "$name: unexpected topic $topic"
done

# ---------------------------------------------------------------- poll
deadline=$(( $(date +%s) + E2E_TIMEOUT ))
pending=("${NAMES[@]}")
while [ "${#pending[@]}" -gt 0 ]; do
  if [ "$(date +%s)" -gt "$deadline" ]; then
    echo "Timed out waiting for: ${pending[*]}" >&2
    exit 1
  fi
  still=()
  for name in "${pending[@]}"; do
    dto="$(curl -fsS "$BASE_URL/api/analyses/$(job "$name")")"
    st="$(jq -r .status <<<"$dto")"
    if [ "$st" = DONE ] || [ "$st" = FAILED ]; then
      echo "$dto" >"$WORK/$name.json"
      echo "  $name (job $(job "$name")) finished: $st"
    else
      still+=("$name")
    fi
  done
  pending=("${still[@]+"${still[@]}"}")
  [ "${#pending[@]}" -gt 0 ] && sleep 3
done

# ---------------------------------------------------------------- checks
field() { jq -r "$2" "$WORK/$1.json"; }

expect() { # name label jq-path expected
  local actual
  actual="$(field "$1" "$3")"
  if [ "$actual" = "$4" ]; then pass "$1 $2 = $actual"; else fail "$1 $2 = $actual (expected $4)"; fi
}

check_common() { # name
  local name="$1"
  if [ -z "${GEMINI_API_KEY:-}" ]; then
    expect "$name" llmAvailable .llmAvailable false
  fi
  if [ "$(field "$name" .status)" = DONE ]; then
    [ "$(field "$name" '.timeCurve | length')" -gt 0 ] && pass "$name timeCurve has points" || fail "$name timeCurve is empty"
    [ "$(field "$name" '.memoryCurve | length')" -gt 0 ] && pass "$name memoryCurve has points" || fail "$name memoryCurve is empty"
    [ "$(field "$name" .finishedAt)" != null ] && pass "$name finishedAt set" || fail "$name finishedAt missing"
  fi
}

echo
echo "Checks"
for name in "${NAMES[@]}"; do check_common "$name"; done

# Bubble sort without an early-exit flag: quadratic in every case, constant extra space.
expect BubbleSort status .status DONE
expect BubbleSort best .measured.best 'O(n²)'
expect BubbleSort average .measured.average 'O(n²)'
expect BubbleSort worst .measured.worst 'O(n²)'
expect BubbleSort space .measured.space 'O(1)'
if [ "$(field BubbleSort .llmAvailable)" = true ]; then
  llm_best="$(field BubbleSort .expected.best)"
  shown="$(field BubbleSort '[.mismatches[] | select(.case == "best")] | length')"
  if [ "$llm_best" = 'O(n²)' ] || [ "$shown" -gt 0 ]; then
    pass "BubbleSort LLM expected best = $llm_best (mismatch listed: $shown)"
  else
    fail "BubbleSort LLM expected best = $llm_best without a mismatch"
  fi
fi

# Reported, not enforced: the measurement is the answer, and some textbook expectations sit at the
# edge of what timing can separate (see "Examples and observed results" in the README).
report() { # name label jq-path textbook
  local actual
  actual="$(field "$1" "$3")"
  if [ "$actual" = "$4" ]; then
    pass "$1 $2 = $actual"
  else
    echo "  diff: $1 $2 measured $actual (textbook $4) - reported, not enforced"
    deviations="$deviations\n- $1 $2: measured $actual, textbook $4"
  fi
}

# Merge sort: textbook O(n log n) time and O(n) auxiliary space. On already-sorted input the
# merges are almost free, so the SORTED curve is close to linear; space is total allocated bytes.
expect MergeSort status .status DONE
report MergeSort best .measured.best 'O(n log n)'
report MergeSort average .measured.average 'O(n log n)'
report MergeSort worst .measured.worst 'O(n log n)'
report MergeSort space .measured.space 'O(n)'

# Binary search: logarithmic.
expect BinarySearch status .status DONE
expect BinarySearch average .measured.average 'O(log n)'
expect BinarySearch worst .measured.worst 'O(log n)'

# Infinite loop: killed when the job budget runs out.
expect InfiniteLoop status .status FAILED
expect InfiniteLoop errorCode .errorCode TIMEOUT

# ---------------------------------------------------------------- report
table="$(
  echo '| Example | Job | Status | Best | Average | Worst | Space | Confidence | Uncertain | LLM | Error |'
  echo '| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |'
  for name in "${NAMES[@]}"; do
    jq -r --arg name "$name" '
      [ $name, .publicId, .status,
        (.measured.best // "—"), (.measured.average // "—"), (.measured.worst // "—"), (.measured.space // "—"),
        (if .confidence == null then "—" else (.confidence * 100 | round | tostring) + "%" end),
        (.uncertain|tostring), (.llmAvailable|tostring),
        (if .errorCode then .errorCode + ": " + ((.errorMessage // "") | gsub("\n"; " ") | .[0:80]) else "—" end)
      ] | "| " + join(" | ") + " |"' "$WORK/$name.json"
  done
)"
curves="$(
  for name in "${NAMES[@]}"; do
    [ "$(field "$name" .status)" = DONE ] || continue
    echo
    echo "#### $name (job $(job "$name"))"
    echo
    echo '| n | sorted ms | random ms | reversed ms | random memory bytes | bytes / n |'
    echo '| --- | --- | --- | --- | --- | --- |'
    jq -r '
      ([.timeCurve[] | {n, k: .shape, v: .value}] + [.memoryCurve[] | select(.shape == "RANDOM") | {n, k: "MEM", v: .value}])
      | group_by(.n)[]
      | (map({(.k): .v}) | add) as $r
      | def f: if . == null then "—" elif . < 0.01 then (. * 1000000 | round | tostring) + " ns" else (. * 1000 | round / 1000 | tostring) end;
        "| \(.[0].n) | \($r.SORTED | f) | \($r.RANDOM | f) | \($r.REVERSED | f) | \(if $r.MEM == null then "—" else ($r.MEM | round | tostring) end) | \(if $r.MEM == null then "—" else ($r.MEM / .[0].n * 10 | round / 10 | tostring) end) |"' "$WORK/$name.json"
  done
)"

echo
echo "Results"
echo "$table"
echo
echo "Curves (time: median ms per call; memory: median allocated bytes per call)"
echo "$curves"

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
  {
    echo "## End-to-end results"
    echo
    echo "$table"
    echo
    echo "### Curves"
    echo "$curves"
  } >>"$GITHUB_STEP_SUMMARY"
fi

if [ -n "${E2E_OUT:-}" ]; then
  for name in "${NAMES[@]}"; do cat "$WORK/$name.json"; done | jq -s . >"$E2E_OUT"
fi

if [ -n "$deviations" ]; then
  echo
  echo "Differences from textbook expectations (reported, not enforced):"
  printf '%b\n' "$deviations"
  if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    { echo; echo "### Differences from textbook expectations"; printf '%b\n' "$deviations"; } >>"$GITHUB_STEP_SUMMARY"
  fi
fi

echo
if [ "$failures" -gt 0 ]; then
  echo "$failures check(s) failed"
  exit 1
fi
echo "All end-to-end checks passed"
