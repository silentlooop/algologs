// Shared Recharts styling using the landing page palette.
export const SERIES = {
  SORTED: { label: 'Sorted (best)', color: '#7E8F6A' },
  RANDOM: { label: 'Random (average)', color: '#9E8360' },
  REVERSED: { label: 'Reversed (worst)', color: '#B96A52' },
  optimized: { label: 'Optimized', color: '#9A9187' },
};

export const SHAPES = ['SORTED', 'RANDOM', 'REVERSED'];

const tick = { fill: '#9A9187', fontSize: 11, fontFamily: '"Geist Pixel Square", monospace' };

export const axisProps = {
  tick,
  axisLine: { stroke: '#D8CFBF' },
  tickLine: { stroke: '#D8CFBF' },
};

export const gridProps = { stroke: '#D8CFBF', strokeDasharray: '3 3', strokeOpacity: 0.7 };

export function formatNTick(n) {
  if (n >= 1_000_000) return `${+(n / 1_000_000).toFixed(1)}M`;
  if (n >= 1000) return `${+(n / 1000).toFixed(n >= 10_000 ? 0 : 1)}k`;
  return String(n);
}

export function ChartTooltip({ active, payload, label, formatValue }) {
  if (!active || !payload?.length) {
    return null;
  }
  return (
    <div className="rounded-sm border border-cream-border bg-white/95 px-3 py-2 text-xs tracking-tight text-ink shadow-[0_1px_0_rgba(38,33,29,0.04)]">
      <div className="font-geist-pixel-square text-ink-secondary">n = {Number(label).toLocaleString('en-US')}</div>
      {payload
        .filter((entry) => entry.value !== null && entry.value !== undefined)
        .map((entry) => (
          <div key={entry.dataKey} className="mt-1 flex items-center gap-2">
            <span className="h-2 w-2 rounded-full" style={{ backgroundColor: entry.color }} />
            <span className="text-ink-secondary">{entry.name}</span>
            <span className="ml-auto pl-3 font-geist-pixel-square">{formatValue(entry.value)}</span>
          </div>
        ))}
    </div>
  );
}

export function Legend({ items }) {
  return (
    <div className="flex flex-wrap items-center gap-x-4 gap-y-1.5">
      {items.map(({ key, label, color, dashed }) => (
        <span key={key} className="inline-flex items-center gap-1.5 text-[0.75rem] tracking-tight text-ink-secondary">
          <span
            className="inline-block h-0 w-4 border-t-2"
            style={{ borderColor: color, borderTopStyle: dashed ? 'dashed' : 'solid' }}
            aria-hidden="true"
          />
          {label}
        </span>
      ))}
    </div>
  );
}

export function ScaleToggle({ logScale, onChange }) {
  return (
    <div className="inline-flex rounded-sm border border-cream-border bg-white/60 p-0.5 text-[0.75rem] tracking-tight" role="group" aria-label="Axis scale">
      {[
        [false, 'Linear'],
        [true, 'Log'],
      ].map(([value, label]) => (
        <button
          key={label}
          type="button"
          onClick={() => onChange(value)}
          aria-pressed={logScale === value}
          className={`rounded-[2px] px-2.5 py-1 font-medium transition-colors duration-150 ${
            logScale === value ? 'bg-black text-white' : 'text-ink-secondary hover:text-[#4f5d4a]'
          }`}
        >
          {label}
        </button>
      ))}
    </div>
  );
}

export function EmptyChart({ children }) {
  return (
    <div className="flex h-full items-center justify-center rounded-md border border-dashed border-cream-border text-[0.82rem] tracking-tight text-ink-muted">
      {children}
    </div>
  );
}
