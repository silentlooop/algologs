export default function Card({ as: Tag = 'div', className = '', padded = true, children, ...props }) {
  return (
    <Tag
      className={`rounded-lg border border-cream-border bg-white/50 backdrop-blur-[2px] ${padded ? 'p-5 sm:p-6' : ''} ${className}`}
      {...props}
    >
      {children}
    </Tag>
  );
}
