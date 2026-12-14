export default function Eyebrow({ as: Tag = 'p', className = '', children }) {
  return <Tag className={`text-[0.8rem] uppercase tracking-tight text-ink-muted ${className}`}>{children}</Tag>;
}
