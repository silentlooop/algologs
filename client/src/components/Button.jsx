import { Link } from 'react-router-dom';

const VARIANTS = {
  // Black button that inverts on hover, as on the landing page.
  primary:
    'rounded-sm border border-black bg-black font-semibold text-white hover:bg-transparent hover:text-black disabled:cursor-not-allowed disabled:opacity-80 disabled:hover:bg-black disabled:hover:text-white',
  secondary:
    'rounded-sm border border-cream-border bg-white/60 font-semibold text-ink hover:border-[#5f6f5b] hover:text-[#4f5d4a] disabled:cursor-not-allowed disabled:opacity-60',
  // Green text link ("Load example").
  link: 'font-semibold text-[#4f5d4a] hover:text-ink disabled:cursor-not-allowed disabled:opacity-60',
};

const SIZES = {
  sm: 'gap-1.5 px-3 py-1.5 text-[0.8rem]',
  md: 'gap-2 px-5 py-3 text-sm',
  lg: 'gap-2 px-6 py-3 text-base',
  field: 'h-11 gap-2 px-6 text-[0.9rem]',
};

export default function Button({ variant = 'primary', size = 'md', to, href, className = '', children, ...props }) {
  const classes = `inline-flex items-center justify-center tracking-tight transition-colors duration-150 ${VARIANTS[variant]} ${
    variant === 'link' ? 'text-[0.85rem]' : SIZES[size]
  } ${className}`;

  if (to) {
    return (
      <Link to={to} className={classes} {...props}>
        {children}
      </Link>
    );
  }
  if (href) {
    return (
      <a href={href} className={classes} {...props}>
        {children}
      </a>
    );
  }
  return (
    <button type="button" className={classes} {...props}>
      {children}
    </button>
  );
}
