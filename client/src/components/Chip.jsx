const TONES = {
  neutral: 'border-cream-border bg-white/60 text-ink-secondary',
  olive: 'border-olive/40 bg-olive/10 text-[#4f5d4a]',
  danger: 'border-danger/40 bg-danger/10 text-danger',
  accent: 'border-accent/40 bg-mist text-accent',
};

export default function Chip({ tone = 'neutral', className = '', children }) {
  return (
    <span className={`inline-flex items-center gap-1.5 rounded-sm border px-2.5 py-1 text-[0.75rem] font-medium tracking-tight ${TONES[tone]} ${className}`}>
      {children}
    </span>
  );
}
