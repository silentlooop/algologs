import { IconCheck } from '@tabler/icons-react';
import LoadingSpinner from '../LoadingSpinner';

export const STEPS = ['Queued', 'Compiling', 'Measuring sorted', 'Measuring random', 'Measuring reversed', 'Classifying', 'Done'];

/** Horizontal stepper. `activeIndex` is the step in progress; steps before it are complete. */
export default function ProgressStepper({ activeIndex }) {
  return (
    <ol className="flex flex-wrap items-center gap-x-2 gap-y-3" aria-label="Analysis progress">
      {STEPS.map((label, index) => {
        const isDone = index < activeIndex || (index === STEPS.length - 1 && activeIndex === index);
        const isActive = index === activeIndex && !isDone;
        return (
          <li key={label} className="flex items-center gap-2" aria-current={isActive ? 'step' : undefined}>
            <span
              className={`flex h-5 w-5 shrink-0 items-center justify-center rounded-full border ${
                isDone ? 'border-olive bg-olive text-white' : isActive ? 'border-transparent' : 'border-cream-border bg-white/60'
              }`}
            >
              {isDone ? <IconCheck size={12} stroke={2.5} /> : isActive ? <LoadingSpinner className="h-5 w-5" /> : null}
            </span>
            <span
              className={`text-[0.82rem] tracking-tight ${
                isActive ? 'font-semibold text-ink' : isDone ? 'text-ink-secondary' : 'text-ink-muted'
              }`}
            >
              {label}
            </span>
            {index < STEPS.length - 1 ? <span className="mx-1 hidden h-px w-5 bg-cream-border sm:block" aria-hidden="true" /> : null}
          </li>
        );
      })}
    </ol>
  );
}
