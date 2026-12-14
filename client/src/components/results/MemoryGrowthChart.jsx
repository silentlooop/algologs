import { useMemo, useState } from 'react';
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import Card from '../Card';
import CardHeader from '../CardHeader';
import { formatBytes } from '../../lib/complexity';
import { ChartTooltip, EmptyChart, SERIES, ScaleToggle, axisProps, formatNTick, gridProps } from './chartTheme';

/** Allocated bytes vs n for the random input shape. */
export default function MemoryGrowthChart({ points, live = false }) {
  const [logScale, setLogScale] = useState(false);

  const data = useMemo(() => {
    const withMemory = points.filter((p) => p.memoryBytes !== undefined && p.memoryBytes !== null);
    const shape = withMemory.some((p) => p.shape === 'RANDOM') ? 'RANDOM' : withMemory[0]?.shape;
    return withMemory
      .filter((p) => p.shape === shape)
      .map((p) => ({ n: p.n, bytes: p.memoryBytes }))
      .sort((a, b) => a.n - b.n);
  }, [points]);

  return (
    <Card className="flex flex-col">
      <CardHeader
        title="Memory growth"
        subtitle="Bytes allocated by solve per call (random input)."
        actions={<ScaleToggle logScale={logScale} onChange={setLogScale} />}
      />
      <div className="h-[240px]">
        {data.length === 0 ? (
          <EmptyChart>{live ? 'Waiting for the first measurement…' : 'No memory measurements recorded.'}</EmptyChart>
        ) : (
          <ResponsiveContainer width="100%" height="100%">
            <LineChart data={logScale ? data.map((row) => ({ ...row, bytes: row.bytes > 0 ? row.bytes : null })) : data} margin={{ top: 8, right: 16, left: 4, bottom: 8 }}>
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
                tickFormatter={formatBytes}
                width={64}
              />
              <Tooltip content={<ChartTooltip formatValue={formatBytes} />} />
              <Line
                type="monotone"
                dataKey="bytes"
                name="Allocated"
                stroke={SERIES.RANDOM.color}
                strokeWidth={2}
                dot={{ r: 2.5, strokeWidth: 0, fill: SERIES.RANDOM.color }}
                activeDot={{ r: 4 }}
                connectNulls
                isAnimationActive={false}
              />
            </LineChart>
          </ResponsiveContainer>
        )}
      </div>
    </Card>
  );
}
