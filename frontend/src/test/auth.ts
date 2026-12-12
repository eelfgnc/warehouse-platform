import type { AuthContextProps } from 'react-oidc-context';

export function fakeJwt(payload: Record<string, unknown>): string {
  const enc = (o: unknown) => btoa(JSON.stringify(o)).replace(/=+$/, '');
  return `${enc({ alg: 'none' })}.${enc(payload)}.sig`;
}

interface FakeAuthOptions {
  roles?: string[];
  authenticated?: boolean;
  isLoading?: boolean;
  error?: Error;
}

/** Minimal stand-in for the value returned by react-oidc-context's useAuth(). */
export function fakeAuth(opts: FakeAuthOptions = {}) {
  const { roles = [], authenticated = true, isLoading = false, error } = opts;
  return {
    isLoading,
    isAuthenticated: authenticated,
    error,
    user: authenticated
      ? {
          access_token: fakeJwt({ roles, seller_id: 's-1' }),
          profile: { sub: 'u-1', preferred_username: 'jane', name: 'Jane Doe' },
        }
      : null,
    signinRedirect: vi.fn(() => Promise.resolve()),
    signoutRedirect: vi.fn(() => Promise.resolve()),
  } as unknown as AuthContextProps & {
    signinRedirect: ReturnType<typeof vi.fn>;
    signoutRedirect: ReturnType<typeof vi.fn>;
  };
}
