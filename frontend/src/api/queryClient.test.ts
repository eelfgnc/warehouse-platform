import { ApiError } from './problem';
import { createQueryClient, shouldRetry } from './queryClient';

describe('shouldRetry', () => {
  it('does not retry client errors', () => {
    expect(shouldRetry(0, new ApiError({ code: 'RESOURCE_NOT_FOUND' }, 404))).toBe(false);
  });

  it('retries server errors and network failures up to three times', () => {
    expect(shouldRetry(0, new ApiError(undefined, 503))).toBe(true);
    expect(shouldRetry(2, new TypeError('Failed to fetch'))).toBe(true);
    expect(shouldRetry(3, new TypeError('Failed to fetch'))).toBe(false);
  });

  it('is the default of the app query client', () => {
    expect(createQueryClient().getDefaultOptions().queries?.retry).toBe(shouldRetry);
  });
});
