import { useEffect, useMemo, useState } from 'react';
import { useParams } from 'react-router-dom';
import { IconArrowLeft } from '@tabler/icons-react';
import Button from '../components/Button';
import Card from '../components/Card';
import Chip from '../components/Chip';
import SectionHeader from '../components/SectionHeader';
import Eyebrow from '../components/Eyebrow';
import ErrorState from '../components/results/ErrorState';
import HeaderCard from '../components/results/HeaderCard';
import MemoryGrowthChart from '../components/results/MemoryGrowthChart';
import OptimizationCard from '../components/results/OptimizationCard';
import ProgressStepper, { STEPS } from '../components/results/ProgressStepper';
import ReportTable from '../components/results/ReportTable';
import TimeGrowthChart from '../components/results/TimeGrowthChart';
import { SpaceComplexityCard, TimeComplexityCard } from '../components/results/ComplexityCards';
import useAnalysis from '../hooks/useAnalysis';

const SHAPE_STEP = { SORTED: 2, RANDOM: 3, REVERSED: 4 };
const CLASSIFYING_STEP = STEPS.indexOf('Classifying');
const IDLE_BEFORE_CLASSIFYING_MS = 2500;

function useNow(enabled, intervalMs = 500) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!enabled) return undefined;
    const timer = setInterval(() => setNow(Date.now()), intervalMs);
    return () => clearInterval(timer);
  }, [enabled, intervalMs]);
  return now;
}

/**
 * The backend reports QUEUED / RUNNING plus individual measurements, so the finer stages are
 * inferred: no measurement yet → compiling; latest measurement's shape → measuring that shape;
 * last shape finished and the stream has gone quiet → classifying.
 */
function activeStep({ status, points, lastShape, lastMeasurementAt }, now) {
  if (status === 'DONE') return STEPS.length - 1;
  if (!status || status === 'QUEUED') return 0;
  if (points.length === 0) return 1;
  const shape = lastShape ?? points[points.length - 1].shape;
  const hasOrderedShapes = points.some((p) => p.shape !== 'RANDOM');
  const finalShape = hasOrderedShapes ? 'REVERSED' : 'RANDOM';
  if (shape === finalShape && lastMeasurementAt && now - lastMeasurementAt > IDLE_BEFORE_CLASSIFYING_MS) {
    return CLASSIFYING_STEP;
  }
  return SHAPE_STEP[shape] ?? 2;
}

function Background() {
  return (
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
  );
}

function LiveCard({ step, connected, pointCount }) {
  return (
    <Card className="animate-fade-in">
      <div className="mb-5 flex flex-col gap-3 border-b border-cream-border pb-4 sm:flex-row sm:items-start sm:justify-between">
        <div>
          <Eyebrow>Analyzing</Eyebrow>
          <h1 className="mt-2 font-sans text-3xl font-medium leading-[0.95] tracking-tighter text-ink sm:text-4xl">
            measuring your <em>solve</em> method
          </h1>
          <p className="mt-3 text-[0.85rem] tracking-tight text-ink-secondary">
            {STEPS[step]}…{' '}
            {pointCount ? (
              <span className="text-ink-muted">
                <span className="font-geist-pixel-square">{pointCount}</span> measurements so far
              </span>
            ) : null}
          </p>
        </div>
        <Chip tone={connected ? 'olive' : 'neutral'}>
          <span className={`h-1.5 w-1.5 rounded-full ${connected ? 'bg-olive' : 'bg-ink-muted'}`} aria-hidden="true" />
          {connected ? 'Live' : 'Polling'}
        </Chip>
      </div>
      <ProgressStepper activeIndex={step} />
    </Card>
  );
}

function LoadingCard() {
  return (
    <Card className="flex items-center gap-3 animate-fade-in">
      <span className="spinner inline-block h-5 w-5" aria-hidden="true" />
      <span className="text-[0.9rem] tracking-tight text-ink-secondary">Loading analysis…</span>
    </Card>
  );
}

export default function ResultsPage() {
  const { publicId } = useParams();
  const state = useAnalysis(publicId);
  const { analysis, status, loadError, connected } = state;
  const points = useMemo(() => Object.values(state.points), [state.points]);
  const running = status === 'QUEUED' || status === 'RUNNING';
  const now = useNow(running);
  const step = activeStep({ ...state, points }, now);

  let content;
  if (!analysis && loadError) {
    content =
      loadError.status === 404 ? (
        <ErrorState
          title="Analysis not found"
          body={`There is no analysis with id ${publicId}. It may have expired, or the link is wrong.`}
        />
      ) : (
        <ErrorState title="Could not load this analysis" body={loadError.message}>
          <div className="mt-4">
            <Button variant="secondary" size="sm" onClick={() => window.location.reload()}>
              Try again
            </Button>
          </div>
        </ErrorState>
      );
  } else if (!analysis && !status) {
    content = <LoadingCard />;
  } else if (status === 'FAILED') {
    content = (
      <div className="space-y-5">
        <ErrorState errorCode={analysis?.errorCode} errorMessage={analysis?.errorMessage} />
        {points.length ? (
          <TimeGrowthChart points={points} subtitle="Measurements recorded before the analysis stopped." />
        ) : null}
      </div>
    );
  } else if (status === 'DONE' && analysis) {
    const llm = analysis.llmAvailable;
    const showOptimization = llm && analysis.speedup && analysis.speedup.factor !== null && analysis.speedup.factor !== undefined;
    content = (
      <div className="space-y-5">
        <HeaderCard analysis={analysis} showHint={!showOptimization} />
        <div className="grid gap-5 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
          <TimeComplexityCard analysis={analysis} />
          <SpaceComplexityCard analysis={analysis} />
        </div>
        <TimeGrowthChart points={points} optimizedWorst={llm ? analysis.optimized?.worst : null} />
        <div className={`grid gap-5 ${showOptimization ? 'lg:grid-cols-2' : ''}`}>
          <MemoryGrowthChart points={points} />
          {showOptimization ? <OptimizationCard analysis={analysis} /> : null}
        </div>
        <ReportTable analysis={analysis} />
      </div>
    );
  } else {
    content = (
      <div className="space-y-5">
        <LiveCard step={step} connected={connected} pointCount={points.length} />
        <TimeGrowthChart points={points} live />
        <MemoryGrowthChart points={points} live />
      </div>
    );
  }

  return (
    <>
      <Background />
      <section className="relative z-10 mx-auto max-w-[1100px] px-4 py-10 sm:px-6 lg:px-8">
        <SectionHeader
          className="mb-8"
          eyebrow={`Analysis #${publicId.slice(0, 8)}`}
          title="complexity report"
          actions={
            <Button variant="secondary" to="/#analyze">
              <IconArrowLeft size={16} stroke={1.8} /> Back to editor
            </Button>
          }
        />
        {content}
      </section>
    </>
  );
}
