import { IconAlertTriangle, IconCircleCheck, IconSparkles } from '@tabler/icons-react';
import Card from '../Card';
import Chip from '../Chip';
import Eyebrow from '../Eyebrow';
import { formatCategory, formatMismatch } from '../../lib/complexity';

function ConfidenceIndicator({ confidence }) {
  if (confidence === null || confidence === undefined) {
    return null;
  }
  const percent = Math.round(Math.max(0, Math.min(1, confidence)) * 100);
  return (
    <div className="w-full sm:w-48">
      <Eyebrow>Measurement confidence</Eyebrow>
      <div className="mt-2 flex items-center gap-3">
        <div
          className="h-1.5 flex-1 overflow-hidden rounded-full bg-cream-border/60"
          role="meter"
          aria-valuemin={0}
          aria-valuemax={100}
          aria-valuenow={percent}
          aria-label="Measurement confidence"
        >
          <div className={`h-full rounded-full ${percent < 15 ? 'bg-danger' : 'bg-olive'}`} style={{ width: `${percent}%` }} />
        </div>
        <span className="font-geist-pixel-square text-lg leading-none tracking-tight text-ink">{percent}%</span>
      </div>
    </div>
  );
}

export default function HeaderCard({ analysis, showHint }) {
  const llm = analysis.llmAvailable;
  const category = llm ? formatCategory(analysis.category) : null;
  const mismatches = llm ? analysis.mismatches ?? [] : [];

  return (
    <Card className="animate-fade-in">
      <div className="flex flex-col gap-6 sm:flex-row sm:items-start sm:justify-between">
        <div className="min-w-0">
          <Eyebrow>{llm ? 'Algorithm' : 'Measured result'}</Eyebrow>
          <h1 className="mt-2 font-sans text-3xl font-medium leading-[0.95] tracking-tighter text-ink sm:text-4xl">
            {llm && analysis.algorithmName ? analysis.algorithmName : 'your algorithm'}
          </h1>

          <div className="mt-4 flex flex-wrap items-center gap-2">
            {category ? <Chip>{category}</Chip> : null}
            {llm && analysis.verified === true ? (
              <Chip tone="olive">
                <IconCircleCheck size={14} stroke={1.8} /> Measurement matches expected
              </Chip>
            ) : null}
            {llm && analysis.verified === false ? (
              <Chip tone="danger">
                <IconAlertTriangle size={14} stroke={1.8} /> Measurement differs from expected
              </Chip>
            ) : null}
            {!llm ? (
              <Chip tone="accent">
                <IconSparkles size={14} stroke={1.8} /> AI insights unavailable
              </Chip>
            ) : null}
          </div>

          {mismatches.length ? (
            <ul className="mt-3 space-y-1 text-[0.85rem] tracking-tight text-danger">
              {mismatches.map((m) => (
                <li key={`${m.case}-${m.measured}-${m.expected}`}>{formatMismatch(m)}</li>
              ))}
            </ul>
          ) : null}

          {!llm ? (
            <p className="mt-3 max-w-xl text-[0.85rem] leading-6 tracking-tight text-ink-secondary">
              The AI assistant did not respond, so the algorithm name, expected complexity and hints are hidden. The
              measured results below are not affected.
            </p>
          ) : null}

          {analysis.uncertain ? (
            <p className="mt-3 max-w-xl text-[0.85rem] leading-6 tracking-tight text-ink-secondary">
              <span className="font-semibold text-accent">Uncertain:</span> the measured curves fit more than one
              growth class almost equally well, so the simpler class is shown.
            </p>
          ) : null}

          {showHint && llm && analysis.hint ? (
            <p className="mt-3 max-w-xl text-[0.85rem] leading-6 tracking-tight text-ink-secondary">{analysis.hint}</p>
          ) : null}
        </div>

        <ConfidenceIndicator confidence={analysis.confidence} />
      </div>
    </Card>
  );
}
