import { QueryClient } from '@tanstack/react-query';
import { ApiError } from './problem';

const MAX_RETRIES = 3;

/** Retries network failures and 5xx; a 4xx answer (not found, no permission) will not change. */
export function shouldRetry(failureCount: number, error: unknown): boolean {
  if (error instanceof ApiError && error.httpStatus !== undefined && error.httpStatus < 500) {
    return false;
  }
  return failureCount < MAX_RETRIES;
}

export function createQueryClient(): QueryClient {
  return new QueryClient({ defaultOptions: { queries: { retry: shouldRetry } } });
}
