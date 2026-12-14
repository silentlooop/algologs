import Eyebrow from './Eyebrow';

/** Eyebrow + title with the landing page's bottom divider; `actions` render on the right. */
export default function SectionHeader({ eyebrow, title, actions, className = '' }) {
  return (
    <div className={`flex flex-col gap-4 border-b border-cream-border pb-6 sm:flex-row sm:items-end sm:justify-between ${className}`}>
      <div>
        {eyebrow ? <Eyebrow>{eyebrow}</Eyebrow> : null}
        {title ? <h2 className="mt-2 font-sans text-2xl font-bold tracking-tighter text-ink sm:text-3xl">{title}</h2> : null}
      </div>
      {actions ? <div className="flex shrink-0 flex-wrap items-center gap-3">{actions}</div> : null}
    </div>
  );
}
