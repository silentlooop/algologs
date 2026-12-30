import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { IconTrash } from '@tabler/icons-react';
import { deleteMyAnalysis, listMyAnalyses } from '../api/analyses';
import Button from '../components/Button';
import Card from '../components/Card';
import Chip from '../components/Chip';
import SectionHeader from '../components/SectionHeader';
import { useAuth } from '../context/AuthContext';
import { formatCategory, formatComplexity } from '../lib/complexity';

const PAGE_SIZE = 10;
const STATUS_TONES = { DONE: 'olive', FAILED: 'danger' };

function HistoryRow({ item, onDelete }) {
  const finished = item.status === 'DONE' || item.status === 'FAILED';
  return (
    <Card padded={false} className="flex items-center gap-3 transition-colors hover:border-[#5f6f5b]">
      <Link to={`/results/${item.publicId}`} className="flex min-w-0 flex-1 flex-wrap items-center gap-x-4 gap-y-2 p-4 sm:p-5">
        <span className="min-w-0 basis-full truncate font-semibold tracking-tight text-ink sm:basis-auto sm:flex-1">
          {item.algorithmName || 'Unnamed algorithm'}
        </span>
        {item.category ? <Chip>{formatCategory(item.category)}</Chip> : null}
        <span className="font-geist-pixel-square text-sm text-ink">{formatComplexity(item.measured.average) ?? '—'}</span>
        <span className="text-[0.8rem] text-ink-muted">{new Date(item.createdAt).toLocaleDateString()}</span>
        <Chip tone={STATUS_TONES[item.status]}>{item.status.toLowerCase()}</Chip>
      </Link>
      <button
        type="button"
        aria-label={`Delete ${item.algorithmName || 'analysis'}`}
        title={finished ? 'Delete' : 'Can be deleted once it has finished'}
        disabled={!finished}
        onClick={() => onDelete(item)}
        className="mr-3 shrink-0 p-2 text-ink-muted transition-colors hover:text-danger disabled:cursor-not-allowed disabled:opacity-40"
      >
        <IconTrash size={17} stroke={1.8} />
      </button>
    </Card>
  );
}

export default function HistoryPage() {
  const { user, ready, openSignIn } = useAuth();
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const userId = user?.id;

  useEffect(() => {
    if (ready && !userId) openSignIn();
    // Only on arrival or sign-out; openSignIn changes identity with every session update.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ready, userId]);

  const load = useCallback(async () => {
    setError(null);
    try {
      const result = await listMyAnalyses({ page, size: PAGE_SIZE });
      // Deleting the last row of the last page leaves it empty: step back one.
      if (!result.items.length && page > 0) setPage(page - 1);
      else setData(result);
    } catch (failure) {
      setError(failure.message);
    }
  }, [page]);

  useEffect(() => {
    setData(null);
    if (userId) load();
  }, [userId, load]);

  const remove = async (item) => {
    if (!window.confirm(`Delete "${item.algorithmName || 'this analysis'}"? Its link will stop working.`)) return;
    try {
      await deleteMyAnalysis(item.publicId);
      await load();
    } catch (failure) {
      setError(failure.message);
    }
  };

  let content;
  if (ready && !user) {
    content = (
      <Card className="flex flex-col items-start gap-3">
        <p className="text-[0.9rem] text-ink-secondary">Sign in to see your history.</p>
        <Button onClick={openSignIn}>Sign in</Button>
      </Card>
    );
  } else if (!data) {
    content = error ? null : <p className="text-[0.9rem] text-ink-secondary">Loading history…</p>;
  } else if (!data.items.length) {
    content = (
      <Card className="flex flex-col items-start gap-3">
        <p className="text-[0.9rem] text-ink-secondary">No analyses yet.</p>
        <Button to="/#analyze">Analyze your code</Button>
      </Card>
    );
  } else {
    content = (
      <>
        <div className="space-y-3">
          {data.items.map((item) => (
            <HistoryRow key={item.publicId} item={item} onDelete={remove} />
          ))}
        </div>
        {data.totalPages > 1 ? (
          <nav className="mt-6 flex items-center justify-center gap-4" aria-label="Pages">
            <Button variant="secondary" size="sm" disabled={page === 0} onClick={() => setPage(page - 1)}>
              Previous
            </Button>
            <span className="text-[0.8rem] text-ink-muted">
              Page {page + 1} of {data.totalPages}
            </span>
            <Button variant="secondary" size="sm" disabled={page + 1 >= data.totalPages} onClick={() => setPage(page + 1)}>
              Next
            </Button>
          </nav>
        ) : null}
      </>
    );
  }

  return (
    <section className="mx-auto max-w-[1100px] px-4 py-10 sm:px-6 lg:px-8">
      <SectionHeader className="mb-8" eyebrow="Your analyses" title="history" />
      {error ? (
        <p role="alert" className="mb-4 text-[0.85rem] text-danger">
          {error}
        </p>
      ) : null}
      {content}
    </section>
  );
}
