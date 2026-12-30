import { useEffect, useRef, useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';

const ITEM = 'block w-full px-4 py-2 text-left text-sm tracking-tight text-ink transition-colors hover:bg-mist';

/** "Sign in", or the avatar with History and Sign out once signed in. */
export default function UserMenu() {
  const { user, ready, openSignIn, signOut } = useAuth();
  const { pathname } = useLocation();
  const [open, setOpen] = useState(false);
  const root = useRef(null);

  useEffect(() => setOpen(false), [pathname]);

  useEffect(() => {
    if (!open) return undefined;
    const close = (event) => {
      if (event.key === 'Escape' || (event.type === 'mousedown' && !root.current.contains(event.target))) setOpen(false);
    };
    window.addEventListener('mousedown', close);
    window.addEventListener('keydown', close);
    return () => {
      window.removeEventListener('mousedown', close);
      window.removeEventListener('keydown', close);
    };
  }, [open]);

  if (!ready) return <span className="h-9 w-9" aria-hidden="true" />;

  if (!user) {
    return (
      <button type="button" onClick={openSignIn} className="font-medium text-ink transition-colors duration-150 hover:text-[#4f5d4a]">
        Sign in
      </button>
    );
  }

  return (
    <div ref={root} className="relative">
      <button
        type="button"
        aria-label="Account menu"
        aria-expanded={open}
        onClick={() => setOpen(!open)}
        className="flex h-9 w-9 items-center justify-center overflow-hidden rounded-full border border-cream-border bg-white text-sm font-semibold uppercase text-ink hover:border-[#5f6f5b]"
      >
        {user.avatarUrl ? (
          <img src={user.avatarUrl} alt="" referrerPolicy="no-referrer" className="h-full w-full object-cover" />
        ) : (
          (user.name || user.email).charAt(0)
        )}
      </button>
      {open ? (
        <div className="absolute right-0 mt-2 w-56 overflow-hidden rounded-lg border border-cream-border bg-white py-1 shadow-sm">
          <p className="truncate border-b border-cream-border px-4 py-2 text-[0.75rem] text-ink-muted">{user.email}</p>
          <Link to="/history" className={ITEM}>
            History
          </Link>
          <button type="button" onClick={signOut} className={ITEM}>
            Sign out
          </button>
        </div>
      ) : null}
    </div>
  );
}
