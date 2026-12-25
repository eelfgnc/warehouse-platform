import { codeOf, isUnconfirmed } from './outcome';
import { ApiError } from './problem';

describe('outcome of a failed command', () => {
  it('reads the code of an API error only', () => {
    expect(codeOf(new ApiError({ code: 'DUPLICATE_SKU' }, 409))).toBe('DUPLICATE_SKU');
    expect(codeOf(new Error('offline'))).toBeUndefined();
  });

  it.each([
    ['no answer', new TypeError('Failed to fetch'), true],
    ['a server in trouble', new ApiError(undefined, 503), true],
    ['an attempt still running', new ApiError({ code: 'IDEMPOTENCY_KEY_IN_PROGRESS' }, 409), true],
    ['a refusal', new ApiError({ code: 'VALIDATION_FAILED' }, 400), false],
  ])('tells whether it may have been carried out: %s', (_case, error, unconfirmed) => {
    expect(isUnconfirmed(error)).toBe(unconfirmed);
  });
});
