/** Only same-site relative paths are accepted as return targets (prevents open redirects). */
export function safeReturnTo(value: unknown): string {
  if (typeof value !== 'string') return '/';
  if (!value.startsWith('/') || value.startsWith('//') || value.includes('\\')) return '/';
  return value;
}

/** Reads `returnTo` from the OIDC sign-in state object. */
export function returnToFromState(state: unknown): string {
  if (state && typeof state === 'object' && 'returnTo' in state) {
    return safeReturnTo((state as { returnTo: unknown }).returnTo);
  }
  return '/';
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
