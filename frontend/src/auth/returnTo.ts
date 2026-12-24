import { hasAuthParams } from 'react-oidc-context';

/** Only same-site relative paths are accepted as return targets (prevents open redirects). */
export function safeReturnTo(value: unknown): string {
  if (typeof value !== 'string') return '/';
  if (!value.startsWith('/') || value.startsWith('//') || value.includes('\\')) return '/';
  // the browser drops tabs and line breaks from addresses: `/\t/host` would become `//host`
  if (/\p{Cc}/u.test(value)) return '/';
  return value;
}

/** Reads `returnTo` from the OIDC sign-in state object. */
export function returnToFromState(state: unknown): string {
  if (state && typeof state === 'object' && 'returnTo' in state) {
    return safeReturnTo((state as { returnTo: unknown }).returnTo);
  }
  return '/';
}

function field(value: unknown, name: string): unknown {
  if (!value || typeof value !== 'object') return undefined;
  return (value as Record<string, unknown>)[name];
}

/**
 * The return target of a failed sign-in attempt, from the error of react-oidc-context: a failed
 * callback carries the stored state (`innerError.state`; the stored entry is gone by then), a failed
 * redirect the arguments it was called with (`args.state`). Both are treated as untrusted.
 */
export function returnToFromError(error: unknown): string {
  return returnToFromState(
    field(field(error, 'args'), 'state') ?? field(field(error, 'innerError'), 'state'),
  );
}

/** `hasAuthParams` for a router location; it reads nothing but the query and the fragment. */
export function isSignInResponse({ search, hash }: { search: string; hash: string }): boolean {
  return hasAuthParams({ search, hash } as Location);
}

const OIDC_RESPONSE_PARAMS = [
  'code',
  'state',
  'session_state',
  'iss',
  'error',
  'error_description',
];

/**
 * Builds the return target from the current location, without OIDC response parameters: a stale
 * `?code=&state=` in the target would make the next page load run a failing sign-in callback again.
 */
export function buildReturnTo(pathname: string, search: string): string {
  const params = new URLSearchParams(search);
  OIDC_RESPONSE_PARAMS.forEach((p) => params.delete(p));
  const query = params.toString();
  return safeReturnTo(query ? `${pathname}?${query}` : pathname);
}
