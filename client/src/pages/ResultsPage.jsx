import { useMemo } from 'react';
import { Link } from 'react-router-dom';
import { Bar, BarChart, CartesianGrid, Legend, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { IconBulb } from '@tabler/icons-react';
import { defaultAnalysisResults, useAlgorithm } from '../context/AlgorithmContext';

function ChartTooltip({ active, payload, label }) {
  if (!active || !payload?.length) {
    return null;
  }

  return (
    <div className="rounded border border-stone-200 bg-white px-3 py-2 text-xs text-stone-700 shadow-sm tracking-tight">
      <div className="font-semibold">n = {label}</div>
      {payload.map((entry) => (
        <div key={entry.dataKey} className="mt-1" style={{ color: entry.color }}>
          {entry.name}: {entry.value}
        </div>
      ))}
    </div>
  );
}

export default function ResultsPage() {
  const { analysisResults } = useAlgorithm();
  const results = analysisResults || defaultAnalysisResults;

  const chartData = useMemo(() => results.graphData || defaultAnalysisResults.graphData, [results]);
  const spaceData = useMemo(() => results.spaceData || defaultAnalysisResults.spaceData, [results]);

  return (
    <>
      <div
        className="pointer-events-none fixed inset-0 z-0"
        style={{
          backgroundImage: "url('/bg-results.png')",
          backgroundSize: 'cover',
          backgroundPosition: 'center',
          backgroundRepeat: 'no-repeat',
          opacity: 0.1,
        }}
      />
      <section className="relative mx-auto max-w-[1100px] px-4 py-10 sm:px-6 lg:px-8">
        <div className="relative z-10 flex items-start gap-6">
          <div className="-mt-1">
            <Link to="/analyze" className="text-sm font-semibold text-stone-500 tracking-tight transition-colors duration-150 hover:text-stone-800">
              ← Back to analyzer
            </Link>
          </div>
          <div className="flex-1 grid gap-5 sm:grid-cols-2 lg:grid-cols-[380px_minmax(0,1fr)] items-center">
        <div className="space-y-5">
          <div className="rounded-xl border border-stone-200 bg-white/80 p-6 shadow-[0_2px_12px_rgba(0,0,0,0.04)] backdrop-blur-[4px]">
            <p className="text-[0.7rem] uppercase tracking-widest text-stone-400">Algorithm</p>
            <h2 className="mt-2 text-2xl font-bold text-stone-900 tracking-tight">{results.algorithmName}</h2>
            <span className="mt-3 inline-flex rounded-full bg-stone-100 px-3 py-1 text-[0.7rem] font-semibold text-stone-600 tracking-tight">
              {results.algorithmType}
            </span>
          </div>

          <div className="rounded-xl border border-stone-200 bg-white/80 p-6 shadow-[0_2px_12px_rgba(0,0,0,0.04)] backdrop-blur-[4px]">
            <p className="text-[0.7rem] uppercase tracking-widest text-stone-400">Time Complexity</p>
            <div className="mt-4 space-y-3">
              {[
                ['Worst', results.timeComplexity.worst, 'text-red-500'],
                ['Average', results.timeComplexity.average, 'text-red-500'],
                ['Best', results.timeComplexity.best, 'text-emerald-600'],
              ].map(([label, value, tone]) => (
                <div key={label} className="flex items-center justify-between">
                  <span className="text-sm text-stone-500">{label}</span>
                  <span className={`font-semibold text-xl ${tone}`}>{value}</span>
                </div>
              ))}
            </div>
          </div>

          <div className="rounded-xl border border-stone-200 bg-white/80 p-6 shadow-[0_2px_12px_rgba(0,0,0,0.04)] backdrop-blur-[4px]">
            <p className="text-[0.7rem] uppercase tracking-widest text-stone-400">Space Complexity</p>
            <div className="mt-4 space-y-3">
              <div className="flex items-center justify-between">
                <span className="text-sm text-stone-500">Overall</span>
                <span className="font-semibold text-xl text-emerald-600">{results.spaceComplexity.overall}</span>
              </div>
              <div className="flex items-center justify-between">
                <span className="text-sm text-stone-500">Nested Loops</span>
                <span className="text-sm font-semibold text-stone-700">{results.spaceComplexity.nestedLoops}</span>
              </div>
              <div className="flex items-center justify-between">
                <span className="text-sm text-stone-500">Recursive</span>
                <span className="text-sm font-semibold text-stone-700">{results.spaceComplexity.recursive ? 'Yes' : 'No'}</span>
              </div>
            </div>
          </div>

          <div className="rounded-xl border border-stone-200 bg-white/80 p-6 shadow-[0_2px_12px_rgba(0,0,0,0.04)] backdrop-blur-[4px]">
            <p className="text-[0.7rem] uppercase tracking-widest text-stone-400">Optimization Suggestions</p>
            <div className="mt-4 space-y-4">
              {results.suggestions.map((suggestion) => (
                <div key={suggestion.text} className="flex gap-3 border-t border-stone-100 pt-4 first:border-t-0 first:pt-0">
                  <IconBulb size={16} stroke={1.8} className="mt-0.5 text-amber-500" />
                  <div className="text-sm leading-6 text-stone-600 tracking-tight">
                    <p className="text-stone-800">{suggestion.text}</p>
                    <p className="mt-1">
                      Expected Speedup: <span className="font-semibold text-emerald-600">{suggestion.speedup}</span>
                    </p>
                  </div>
                </div>
              ))}
            </div>
          </div>
        </div>

        <div className="space-y-5">
          <div className="rounded-xl border border-stone-200 bg-white/80 p-6 shadow-[0_2px_12px_rgba(0,0,0,0.04)] backdrop-blur-[4px]">
            <p className="text-[0.7rem] uppercase tracking-widest text-stone-400">Growth Curve Comparison</p>
            <div className="mt-4 h-[200px]">
              <ResponsiveContainer width="100%" height="100%">
                <LineChart data={chartData} margin={{ top: 10, right: 20, left: 0, bottom: 0 }}>
                  <CartesianGrid stroke="#e7e5e4" strokeDasharray="3 3" />
                  <XAxis dataKey="n" tick={{ fill: '#78716c', fontSize: 11 }} axisLine={{ stroke: '#d6d3d1' }} tickLine={{ stroke: '#d6d3d1' }} label={{ value: 'n', position: 'insideBottom', offset: -1, fill: '#78716c' }} />
                  <YAxis tick={{ fill: '#78716c', fontSize: 11 }} axisLine={{ stroke: '#d6d3d1' }} tickLine={{ stroke: '#d6d3d1' }} label={{ value: '', angle: -90, position: 'insideLeft', fill: '#78716c', offset: 15 }} />
                  <Tooltip content={<ChartTooltip />} />
                  <Line type="monotone" dataKey="current" name="Current: O(n²)" stroke="#ef4444" strokeWidth={2} dot={false} />
                  <Line type="monotone" dataKey="optimized" name="Optimized: O(n log n)" stroke="#10b981" strokeWidth={2} strokeDasharray="5 5" dot={false} />
                  <Legend wrapperStyle={{ fontSize: '11px' }} />
                </LineChart>
              </ResponsiveContainer>
            </div>
          </div>

          <div className="rounded-xl border border-stone-200 bg-white/80 p-6 shadow-[0_2px_12px_rgba(0,0,0,0.04)] backdrop-blur-[4px]">
            <p className="text-[0.7rem] uppercase tracking-widest text-stone-400">Space Usage by Category</p>
            <div className="mt-4 h-[200px]">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={spaceData} margin={{ top: 10, right: 20, left: 0, bottom: 0 }}>
                  <CartesianGrid stroke="#e7e5e4" strokeDasharray="3 3" />
                  <XAxis dataKey="name" tick={{ fill: '#78716c', fontSize: 11 }} axisLine={{ stroke: '#d6d3d1' }} tickLine={{ stroke: '#d6d3d1' }} />
                  <YAxis tick={{ fill: '#78716c', fontSize: 11 }} axisLine={{ stroke: '#d6d3d1' }} tickLine={{ stroke: '#d6d3d1' }} />
                  <Tooltip content={<ChartTooltip />} />
                  <Bar dataKey="value" fill="#10b981" opacity={0.7} radius={[4, 4, 0, 0]} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          </div>

          <div className="rounded-xl border border-stone-200 bg-white/80 p-6 shadow-[0_2px_12px_rgba(0,0,0,0.04)] backdrop-blur-[4px]">
            <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
              <p className="text-[0.7rem] uppercase tracking-widest text-stone-400">Complexity Report</p>
              <button className="inline-flex items-center justify-center rounded-lg bg-stone-900 px-4 py-2 text-xs font-semibold text-white tracking-tight transition-colors duration-150 hover:bg-stone-700">
                Export Report ↓
              </button>
            </div>

            <div className="mt-6 overflow-hidden rounded-lg border border-stone-200">
              <table className="w-full border-collapse text-left text-sm tracking-tight">
                <thead>
                  <tr className="bg-stone-50">
                    <th className="py-3.5 pl-5 pr-4 font-semibold text-stone-500">Metric</th>
                    <th className="py-3.5 pr-4 font-semibold text-stone-500">Current</th>
                    <th className="py-3.5 pr-4 font-semibold text-stone-500">Optimized</th>
                  </tr>
                </thead>
                <tbody>
                  {[
                    ['Time (Worst)', results.timeComplexity.worst, 'O(n log n)'],
                    ['Time (Avg)', results.timeComplexity.average, 'O(n log n)'],
                    ['Time (Best)', results.timeComplexity.best, 'O(n log n)'],
                    ['Space', results.spaceComplexity.overall, 'O(log n)'],
                  ].map(([metric, current, optimized], i) => (
                    <tr key={metric} className={`border-t border-stone-100 ${i === 0 ? '' : ''}`}>
                      <td className="py-3.5 pl-5 pr-4 text-stone-500">{metric}</td>
                      <td className="py-3.5 pr-4 font-semibold text-stone-800">{current}</td>
                      <td className="py-3.5 pr-4 font-semibold text-emerald-600">{optimized}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      </div>
    </div>
    </section>
    </>
  );
}
