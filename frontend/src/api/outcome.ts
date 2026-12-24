import { ApiError } from './problem';

export const codeOf = (error: unknown): string | undefined =>
  error instanceof ApiError ? error.problem?.code : undefined;

/**
 * Whether a failed command may have been carried out all the same: no answer, an answer of a server
 * in trouble, or a first attempt that is still running.
 */
export function isUnconfirmed(error: unknown): boolean {
  if (!(error instanceof ApiError)) return true;
  if (codeOf(error) === 'IDEMPOTENCY_KEY_IN_PROGRESS') return true;
  return (error.httpStatus ?? 500) >= 500;
}
