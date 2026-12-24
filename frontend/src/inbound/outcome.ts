import { ApiError } from '../api/problem';

/** Replaces the general text, which blames someone else: it may be the seller's own earlier save. */
export const CHANGED_MESSAGE =
  'This shipment was changed in the meantime, possibly by an earlier attempt of yours. Reload it and check it.';

export const STALE_MESSAGE =
  'This shipment was changed in the meantime. Close this dialog and check it before you try again.';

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
