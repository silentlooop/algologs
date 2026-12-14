import { formatComplexity } from '../lib/complexity';

const SIZES = {
  sm: 'text-sm',
  md: 'text-base',
  lg: 'text-2xl sm:text-[1.7rem]',
};

const TONES = {
  ink: 'text-ink',
  muted: 'text-ink-muted',
  olive: 'text-olive',
  accent: 'text-accent',
  danger: 'text-danger',
};

/** A Big-O value in Geist Pixel Square. Accepts enum names (O_N2) or display strings (O(n²)). */
export default function ComplexityValue({ value, size = 'md', tone = 'ink', className = '' }) {
  const display = formatComplexity(value);
  return (
    <span className={`font-geist-pixel-square leading-tight tracking-tight ${SIZES[size]} ${TONES[tone]} ${className}`}>
      {display ?? '—'}
    </span>
  );
}
