import type { AuthContextProps } from 'react-oidc-context';

export function fakeJwt(payload: Record<string, unknown>): string {
  const enc = (o: unknown) => btoa(JSON.stringify(o)).replace(/=+$/, '');
  return `${enc({ alg: 'none' })}.${enc(payload)}.sig`;
}

interface FakeAuthOptions {
  roles?: string[];
  /** Extra or overriding access token claims (e.g. warehouse_ids). */
  claims?: Record<string, unknown>;
  authenticated?: boolean;
  isLoading?: boolean;
  error?: Error & { source?: string };
}

/** Minimal stand-in for the value returned by react-oidc-context's useAuth(). */
export function fakeAuth(opts: FakeAuthOptions = {}) {
  const { roles = [], claims = {}, authenticated = true, isLoading = false, error } = opts;
  return {
    isLoading,
    isAuthenticated: authenticated,
    error,
    user: authenticated
      ? {
          access_token: fakeJwt({ roles, seller_id: 's-1', ...claims }),
          profile: { sub: 'u-1', preferred_username: 'jane', name: 'Jane Doe' },
        }
      : null,
    signinRedirect: vi.fn(() => Promise.resolve()),
    signoutRedirect: vi.fn(() => Promise.resolve()),
    signinSilent: vi.fn(() => Promise.resolve(null)),
    removeUser: vi.fn(() => Promise.resolve()),
  } as unknown as AuthContextProps & {
    signinRedirect: ReturnType<typeof vi.fn>;
    signoutRedirect: ReturnType<typeof vi.fn>;
    signinSilent: ReturnType<typeof vi.fn>;
    removeUser: ReturnType<typeof vi.fn>;
  };
}
