import { IconAlertTriangle, IconArrowLeft } from '@tabler/icons-react';
import Button from '../Button';
import Card from '../Card';
import Chip from '../Chip';
import Eyebrow from '../Eyebrow';
import { ERROR_MESSAGES, GENERIC_ERROR } from '../../lib/complexity';

const MONO_CODES = new Set(['COMPILE_ERROR', 'RUNTIME_EXCEPTION']);

/** Renders `code` spans written as `like this` inside a sentence. */
function withCode(text) {
  return text.split(/(`[^`]+`)/).map((part, i) =>
    part.startsWith('`') ? (
      <code key={i} className="font-geist-pixel-square text-ink">
        {part.slice(1, -1)}
      </code>
    ) : (
      part
    ),
  );
}

export default function ErrorState({ errorCode, errorMessage, title, body, backTo = '/#analyze', children }) {
  const info = ERROR_MESSAGES[errorCode] ?? GENERIC_ERROR;
  return (
    <Card className="animate-fade-in">
      <div className="flex items-start gap-4">
        <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-sm border border-danger/40 bg-danger/10 text-danger">
          <IconAlertTriangle size={18} stroke={1.8} />
        </span>
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <Eyebrow>Analysis failed</Eyebrow>
            {errorCode ? <Chip tone="danger">{errorCode}</Chip> : null}
          </div>
          <h1 className="mt-2 font-sans text-2xl font-bold tracking-tighter text-ink sm:text-3xl">{title ?? info.title}</h1>
          <p className="mt-2 max-w-2xl text-[0.9rem] leading-6 tracking-tight text-ink-secondary">{withCode(body ?? info.body)}</p>

          {errorMessage ? (
            MONO_CODES.has(errorCode) ? (
              <pre
                className="mt-4 max-h-[320px] overflow-auto whitespace-pre-wrap rounded-md border border-cream-border bg-code-bg p-4 text-[0.8rem] leading-5 text-cream"
                style={{ fontFamily: "Menlo, Monaco, 'Courier New', monospace", letterSpacing: 0 }}
              >
                {errorMessage}
              </pre>
            ) : (
              <p className="mt-3 text-[0.85rem] tracking-tight text-ink-muted">{errorMessage}</p>
            )
          ) : null}

          {children}

          <div className="mt-6">
            <Button to={backTo}>
              <IconArrowLeft size={16} stroke={1.8} /> Back to editor
            </Button>
          </div>
        </div>
      </div>
    </Card>
  );
}
