import { useEffect, useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { IconBrandGithub } from '@tabler/icons-react';
import UserMenu from './UserMenu';

export default function Navbar() {
  const { pathname } = useLocation();
  const isLanding = pathname === '/';
  const [isSolid, setIsSolid] = useState(!isLanding);

  useEffect(() => {
    if (!isLanding) {
      setIsSolid(true);
      return undefined;
    }

    setIsSolid(false);

    const hero = document.querySelector('[data-hero]');
    if (!hero) {
      return undefined;
    }

    const observer = new IntersectionObserver(
      ([entry]) => {
        setIsSolid(!entry.isIntersecting);
      },
      { threshold: 0, rootMargin: '-1px 0px 0px 0px' },
    );

    observer.observe(hero);

    return () => observer.disconnect();
  }, [isLanding, pathname]);

  return (
    <header
      className={`fixed inset-x-0 top-0 z-50 transition-[background-color,border-color,box-shadow] duration-200 ${
        isSolid ? 'border-b border-cream-border/50 bg-white/60 shadow-[0_1px_0_rgba(38,33,29,0.04)] backdrop-blur-lg' : 'bg-transparent'
      }`}
    >
      <div className="mx-auto flex w-full max-w-[1100px] items-center justify-between px-6 py-3.5 sm:px-8 lg:px-10">
        <Link to="/" className="font-geist-pixel-square text-lg font-semibold tracking-tight text-ink">
          algologs
        </Link>

        {isSolid ? (
          <nav className="flex items-center gap-5 sm:gap-6">
            <a
              href="https://github.com/silentlooop/algologs"
              target="_blank"
              rel="noreferrer"
              aria-label="GitHub"
              className="inline-flex h-9 w-9 items-center justify-center rounded-md border border-cream-border bg-white text-ink transition-colors duration-150 hover:border-[#5f6f5b] hover:text-[#4f5d4a]"
            >
              <IconBrandGithub size={18} stroke={1.8} />
            </a>
            <a
              href="/#analyze"
              className="inline-flex items-center justify-center rounded-md border border-black bg-black px-4 py-2 text-sm font-medium text-white transition-colors duration-150 hover:bg-transparent hover:text-black"
            >
              Analyze
            </a>
            <UserMenu />
          </nav>
        ) : (
          <nav className="flex items-center gap-6 text-base">
            <a href="/#analyze" className="font-medium text-ink transition-colors duration-150 hover:text-[#4f5d4a]">
              Analyze
            </a>
            <a
              href="https://github.com/silentlooop/algologs"
              target="_blank"
              rel="noreferrer"
              className="inline-flex items-center gap-2 font-medium text-ink transition-colors duration-150 hover:text-[#4f5d4a]"
            >
              <IconBrandGithub size={20} stroke={1.8} />
              <span className="hidden sm:inline">GitHub</span>
            </a>
            <UserMenu />
          </nav>
        )}
      </div>
    </header>
  );
}
