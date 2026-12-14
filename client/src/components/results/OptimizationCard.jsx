import { IconBulb } from '@tabler/icons-react';
import Card from '../Card';
import CardHeader from '../CardHeader';
import ComplexityValue from '../ComplexityValue';
import Eyebrow from '../Eyebrow';
import { formatN, formatSpeedup } from '../../lib/complexity';

export default function OptimizationCard({ analysis }) {
  const speedup = formatSpeedup(analysis.speedup?.factor);
  return (
    <Card className="flex flex-col animate-fade-in">
      <CardHeader title="Optimization" subtitle="A hint, never code: the idea is yours to implement." />
      <div className="flex items-baseline gap-2">
        <span className="font-geist-pixel-square text-3xl leading-none tracking-tight text-olive">{speedup}</span>
        <span className="text-[0.9rem] tracking-tight text-ink-secondary">
          faster at n = <span className="font-geist-pixel-square">{formatN(analysis.speedup.atN ?? 1000)}</span>
        </span>
      </div>

      {analysis.hint ? (
        <div className="mt-5 flex gap-3 border-t border-cream-border pt-4">
          <IconBulb size={18} stroke={1.8} className="mt-0.5 shrink-0 text-accent" />
          <p className="text-[0.9rem] leading-6 tracking-tight text-ink">{analysis.hint}</p>
        </div>
      ) : null}

      <div className="mt-5 grid grid-cols-2 gap-4 border-t border-cream-border pt-4">
        <div>
          <Eyebrow>Optimized time</Eyebrow>
          <ComplexityValue value={analysis.optimized?.worst} tone="olive" className="mt-1 block" />
        </div>
        <div>
          <Eyebrow>Optimized space</Eyebrow>
          <ComplexityValue value={analysis.optimized?.space} tone="olive" className="mt-1 block" />
        </div>
      </div>
    </Card>
  );
}
