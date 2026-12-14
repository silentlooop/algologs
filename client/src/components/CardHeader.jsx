/** Small header row inside a card: label + optional sub-label, actions on the right, divider below. */
export default function CardHeader({ title, subtitle, actions, className = '' }) {
  return (
    <div className={`mb-4 flex items-start justify-between gap-4 border-b border-cream-border pb-4 ${className}`}>
      <div>
        <div className="text-[0.82rem] font-medium tracking-tight text-ink-secondary">{title}</div>
        {subtitle ? <div className="mt-1 text-[0.75rem] tracking-tight text-ink-muted">{subtitle}</div> : null}
      </div>
      {actions ? <div className="flex shrink-0 items-center gap-3">{actions}</div> : null}
    </div>
  );
}
