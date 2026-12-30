import { useEffect, useState } from 'react';
import { GoogleLogin, GoogleOAuthProvider } from '@react-oauth/google';
import { IconX } from '@tabler/icons-react';
import { requestOtp, signInWithGoogle, verifyOtp } from '../../api/client';
import Button from '../Button';
import Card from '../Card';
import LoadingSpinner from '../LoadingSpinner';
import OtpInput from './OtpInput';

const GOOGLE_CLIENT_ID = import.meta.env.VITE_GOOGLE_CLIENT_ID;
const RESEND_SECONDS = 60;

function describe(error) {
  switch (error.code) {
    case 'OTP_INVALID': {
      const left = error.body?.remainingAttempts;
      return left ? `Wrong code. ${left} ${left === 1 ? 'attempt' : 'attempts'} left.` : 'Wrong code.';
    }
    case 'OTP_EXPIRED':
      return 'That code has expired. Send a new one.';
    case 'OTP_TOO_MANY_ATTEMPTS':
      return 'Too many wrong attempts. Send a new code.';
    default:
      return error.status === 429 && error.retryAfter
        ? `Too many requests. Try again in ${error.retryAfter} s.`
        : error.message;
  }
}

/** Google or emailed-code sign-in. The caller unmounts it once a user is signed in. */
export default function SignInModal({ onClose }) {
  const [email, setEmail] = useState('');
  const [codeSent, setCodeSent] = useState(false);
  const [code, setCode] = useState('');
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const [cooldown, setCooldown] = useState(0);

  useEffect(() => {
    const onKey = (event) => event.key === 'Escape' && onClose();
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  useEffect(() => {
    if (cooldown <= 0) return undefined;
    const timer = setTimeout(() => setCooldown(cooldown - 1), 1000);
    return () => clearTimeout(timer);
  }, [cooldown]);

  const run = async (action) => {
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (failure) {
      setError(describe(failure));
    } finally {
      setBusy(false);
    }
  };

  const sendCode = () =>
    run(async () => {
      await requestOtp(email.trim());
      setCodeSent(true);
      setCode('');
      setCooldown(RESEND_SECONDS);
    });

  const changeCode = (next) => {
    setCode(next);
    if (next.length === 6 && !busy) {
      run(() => verifyOtp(email.trim(), next));
    }
  };

  return (
    <div
      className="fixed inset-0 z-[60] flex items-center justify-center bg-ink/30 px-4 backdrop-blur-sm"
      onMouseDown={(event) => event.target === event.currentTarget && onClose()}
    >
      <Card role="dialog" aria-modal="true" aria-label="Sign in" className="w-full max-w-sm !bg-cream animate-fade-in">
        <div className="flex items-start justify-between gap-4">
          <h2 className="font-sans text-2xl font-bold tracking-tighter text-ink">Sign in</h2>
          <button type="button" aria-label="Close" onClick={onClose} className="text-ink-muted transition-colors hover:text-ink">
            <IconX size={18} stroke={1.8} />
          </button>
        </div>
        <p className="mt-1 text-[0.85rem] tracking-tight text-ink-secondary">Keep your history and get higher limits.</p>

        {GOOGLE_CLIENT_ID ? (
          <>
            <div className="mt-5 flex justify-center">
              <GoogleOAuthProvider clientId={GOOGLE_CLIENT_ID}>
                <GoogleLogin
                  width="300"
                  onSuccess={({ credential }) => run(() => signInWithGoogle(credential))}
                  onError={() => setError('Google sign-in failed. Please try again.')}
                />
              </GoogleOAuthProvider>
            </div>
            <div className="mt-5 flex items-center gap-3 text-[0.75rem] uppercase text-ink-muted">
              <span className="h-px flex-1 bg-cream-border" />
              or
              <span className="h-px flex-1 bg-cream-border" />
            </div>
          </>
        ) : null}

        {codeSent ? (
          <div className="mt-5">
            <p className="mb-3 text-[0.85rem] tracking-tight text-ink-secondary">
              Enter the 6-digit code sent to <span className="break-all text-ink">{email.trim()}</span>.
            </p>
            <OtpInput value={code} onChange={changeCode} disabled={busy} />
            <div className="mt-3 flex items-center justify-between">
              <Button
                variant="link"
                onClick={() => {
                  setCodeSent(false);
                  setError(null);
                }}
              >
                Change email
              </Button>
              <Button variant="link" onClick={sendCode} disabled={busy || cooldown > 0}>
                {cooldown > 0 ? `Resend in ${cooldown} s` : 'Resend code'}
              </Button>
            </div>
          </div>
        ) : (
          <form
            className="mt-5"
            onSubmit={(event) => {
              event.preventDefault();
              sendCode();
            }}
          >
            <label className="block">
              <span className="mb-2 block text-[0.82rem] font-medium tracking-tight text-ink-secondary">Email</span>
              <input
                type="email"
                required
                autoFocus
                autoComplete="email"
                value={email}
                onChange={(event) => setEmail(event.target.value)}
                className="h-11 w-full rounded-sm border border-cream-border bg-white/60 px-3 text-[0.9rem] tracking-tight text-ink outline-none transition-colors duration-150 focus:border-[#5f6f5b]"
              />
            </label>
            <Button type="submit" size="field" disabled={busy} className="mt-3 w-full">
              {busy ? <LoadingSpinner /> : null}
              <span>Send code</span>
            </Button>
          </form>
        )}

        {error ? (
          <p role="alert" className="mt-3 text-[0.85rem] tracking-tight text-danger">
            {error}
          </p>
        ) : null}
      </Card>
    </div>
  );
}
