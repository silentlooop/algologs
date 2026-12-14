import Card from '../Card';
import CardHeader from '../CardHeader';
import ComplexityValue from '../ComplexityValue';
import Eyebrow from '../Eyebrow';
import { isKnownClass } from '../../lib/complexity';
import { SERIES } from './chartTheme';

function Metric({ label, color, measured, expected, showExpected, mismatch }) {
  return (
    <div className="min-w-0">
      <Eyebrow className="flex items-center gap-1.5">
        {color ? <span className="h-2 w-2 rounded-full" style={{ backgroundColor: color }} aria-hidden="true" /> : null}
        {label}
      </Eyebrow>
      <div className="mt-2">
        <ComplexityValue value={measured} size={!measured || isKnownClass(measured) ? 'lg' : 'sm'} />
      </div>
      {showExpected ? (
        <div className="mt-1.5 flex items-baseline gap-1.5 text-[0.75rem] tracking-tight text-ink-muted">
          expected <ComplexityValue value={expected} size="sm" tone={mismatch ? 'danger' : 'muted'} />
        </div>
      ) : null}
    </div>
  );
}

function hasMismatch(analysis, key) {
  return (analysis.mismatches ?? []).some((m) => m.case === key);
}

export function TimeComplexityCard({ analysis }) {
  const llm = analysis.llmAvailable;
  const rows = [
    ['best', 'Best · sorted', SERIES.SORTED.color],
    ['average', 'Average · random', SERIES.RANDOM.color],
    ['worst', 'Worst · reversed', SERIES.REVERSED.color],
  ];
  return (
    <Card className="animate-fade-in">
      <CardHeader title="Time complexity" subtitle={llm ? 'Measured on generated inputs; expected from code analysis.' : 'Measured on generated inputs.'} />
      <div className="grid grid-cols-1 gap-5 sm:grid-cols-3">
        {rows.map(([key, label, color]) => (
          <Metric
            key={key}
            label={label}
            color={color}
            measured={analysis.measured?.[key]}
            expected={analysis.expected?.[key]}
            showExpected={llm && Boolean(analysis.expected)}
            mismatch={hasMismatch(analysis, key)}
          />
        ))}
      </div>
    </Card>
  );
}

export function SpaceComplexityCard({ analysis }) {
  const llm = analysis.llmAvailable;
  return (
    <Card className="animate-fade-in">
      <CardHeader title="Space complexity" subtitle="Auxiliary memory allocated by solve." />
      <Metric
        label="Space · random"
        measured={analysis.measured?.space}
        expected={analysis.expected?.space}
        showExpected={llm && Boolean(analysis.expected)}
        mismatch={hasMismatch(analysis, 'space')}
      />
    </Card>
  );
}
