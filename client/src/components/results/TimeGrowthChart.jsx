import { useMemo, useState } from 'react';
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import Card from '../Card';
import CardHeader from '../CardHeader';
import { formatComplexity, formatMs, growthFunction } from '../../lib/complexity';
import { ChartTooltip, EmptyChart, Legend, SERIES, SHAPES, ScaleToggle, axisProps, formatNTick, gridProps } from './chartTheme';

/**
 * Time vs n for each input shape, plus an optional dashed "optimized" reference curve scaled to
 * the measured worst-case data at the smallest n.
 */
export default function TimeGrowthChart({ points, optimizedWorst, live = false, subtitle }) {
  const [logScale, setLogScale] = useState(false);

  const { data, shapes, hasOptimized } = useMemo(() => {
    const byN = new Map();
    const present = new Set();
    for (const p of points) {
      if (p.timeMs === undefined || p.timeMs === null) continue;
      present.add(p.shape);
      const row = byN.get(p.n) ?? { n: p.n };
      row[p.shape] = p.timeMs;
      byN.set(p.n, row);
    }
    const rows = [...byN.values()].sort((a, b) => a.n - b.n);

    const f = growthFunction(optimizedWorst);
    const refShape = present.has('REVERSED') ? 'REVERSED' : present.has('RANDOM') ? 'RANDOM' : [...present][0];
    const anchor = rows.find((row) => row[refShape] > 0);
    let withOptimized = false;
    if (f && anchor) {
      const scale = anchor[refShape] / f(anchor.n);
      const maxMeasured = Math.max(...rows.flatMap((row) => SHAPES.map((s) => row[s] ?? 0)));
      for (const row of rows) {
        const value = scale * f(row.n);
        // Keep the reference readable: cap runaway curves (e.g. 2ⁿ) at the chart's measured range.
        row.optimized = Number.isFinite(value) && value <= maxMeasured * 4 ? value : null;
      }
      withOptimized = true;
    }

    return { data: rows, shapes: SHAPES.filter((s) => present.has(s)), hasOptimized: withOptimized };
  }, [points, optimizedWorst]);

  const plotted = logScale
    ? data.map((row) => Object.fromEntries(Object.entries(row).map(([k, v]) => [k, k !== 'n' && !(v > 0) ? null : v])))
    : data;

  const legendItems = [
    ...shapes.map((s) => ({ key: s, label: SERIES[s].label, color: SERIES[s].color })),
    ...(hasOptimized
      ? [{ key: 'optimized', label: `Optimized ${formatComplexity(optimizedWorst)}`, color: SERIES.optimized.color, dashed: true }]
      : []),
  ];

  return (
    <Card>
      <CardHeader
        title="Time growth"
        subtitle={subtitle ?? 'Median running time of solve for each input size n.'}
        actions={<ScaleToggle logScale={logScale} onChange={setLogScale} />}
      />
      {legendItems.length ? <Legend items={legendItems} /> : null}
      <div className="mt-4 h-[280px]">
        {data.length === 0 ? (
          <EmptyChart>{live ? 'Waiting for the first measurement…' : 'No measurements recorded.'}</EmptyChart>
        ) : (
          <ResponsiveContainer width="100%" height="100%">
            <LineChart data={plotted} margin={{ top: 8, right: 16, left: 4, bottom: 8 }}>
              <CartesianGrid {...gridProps} />
              <XAxis
                {...axisProps}
                dataKey="n"
                type="number"
                scale={logScale ? 'log' : 'linear'}
                domain={['dataMin', 'dataMax']}
                ticks={logScale ? data.map((row) => row.n) : undefined}
                tickFormatter={formatNTick}
                allowDataOverflow
              />
              <YAxis
                {...axisProps}
                type="number"
                scale={logScale ? 'log' : 'linear'}
                domain={logScale ? ['auto', 'auto'] : [0, 'auto']}
                tickFormatter={formatMs}
                width={64}
              />
              <Tooltip content={<ChartTooltip formatValue={formatMs} />} />
              {shapes.map((shape) => (
                <Line
                  key={shape}
                  type="monotone"
                  dataKey={shape}
                  name={SERIES[shape].label}
                  stroke={SERIES[shape].color}
                  strokeWidth={2}
                  dot={{ r: 2.5, strokeWidth: 0, fill: SERIES[shape].color }}
                  activeDot={{ r: 4 }}
                  connectNulls
                  isAnimationActive={false}
                />
              ))}
              {hasOptimized ? (
                <Line
                  type="monotone"
                  dataKey="optimized"
                  name={`Optimized ${formatComplexity(optimizedWorst)}`}
                  stroke={SERIES.optimized.color}
                  strokeWidth={1.75}
                  strokeDasharray="5 5"
                  dot={false}
                  connectNulls
                  isAnimationActive={false}
                />
              ) : null}
            </LineChart>
          </ResponsiveContainer>
        )}
      </div>
    </Card>
  );
}
