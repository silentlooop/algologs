import { createContext, useContext, useEffect, useMemo, useState } from 'react';
import { getSession, onSessionChange, refreshSession } from '../api/apiClient';
import { logout } from '../api/client';
import SignInModal from '../components/auth/SignInModal';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const [session, setSession] = useState(getSession);
  // False until the first refresh answers, so the UI does not flash "Sign in" at a signed-in user.
  const [ready, setReady] = useState(false);
  const [signInOpen, setSignInOpen] = useState(false);

  useEffect(() => {
    const unsubscribe = onSessionChange(setSession);
    // The access token lives in memory only; the refresh cookie restores it after a reload.
    refreshSession().finally(() => {
      setSession(getSession());
      setReady(true);
    });
    return unsubscribe;
  }, []);

  const value = useMemo(
    () => ({
      user: session.user,
      ready,
      openSignIn: () => setSignInOpen(true),
      signOut: () => logout().catch(() => {}),
    }),
    [session, ready],
  );

  return (
    <AuthContext.Provider value={value}>
      {children}
      {signInOpen && !session.user ? <SignInModal onClose={() => setSignInOpen(false)} /> : null}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  return useContext(AuthContext);
}
