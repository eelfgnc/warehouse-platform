import { createApiClient } from './client';
import { ApiError, parseProblem, unwrap } from './problem';
import { mapProblemErrors, applyProblemToForm, toFormPath } from './problemForm';
import {
  errorCorrelationId,
  errorMessage,
  GENERIC_ERROR_MESSAGE,
  NETWORK_ERROR_MESSAGE,
  problemMessage,
} from './problemMessages';

const validation = {
  type: 'urn:wfp:problem:validation-failed',
  title: 'Validation failed',
  status: 422,
  code: 'VALIDATION_FAILED',
  correlationId: 'abc123',
  extra: 'ignored',
  errors: [
    { field: 'lines[0].quantity', code: 'MAX_EXCEEDED', message: 'must be at most 3' },
    { field: 'sku', code: 'REQUIRED' },
    { nope: true },
  ],
};

describe('parseProblem', () => {
  it('parses known fields, drops malformed errors and tolerates unknown fields', () => {
    const p = parseProblem(validation);
    expect(p?.code).toBe('VALIDATION_FAILED');
    expect(p?.errors).toHaveLength(2);
  });

  it('returns undefined for non-problem bodies', () => {
    expect(parseProblem(undefined)).toBeUndefined();
    expect(parseProblem('x')).toBeUndefined();
    expect(parseProblem([])).toBeUndefined();
    expect(parseProblem({})).toBeUndefined();
  });
});

describe('unwrap', () => {
  it('returns data', () => {
    expect(unwrap({ data: 5, response: new Response() })).toBe(5);
  });
  it('throws ApiError with problem and status', () => {
    try {
      unwrap({ error: validation, response: new Response(null, { status: 422 }) });
      expect.unreachable();
    } catch (e) {
      expect(e).toBeInstanceOf(ApiError);
      expect((e as ApiError).problem?.code).toBe('VALIDATION_FAILED');
      expect((e as ApiError).httpStatus).toBe(422);
    }
  });
});

describe('unwrap with the API client', () => {
  type Api = { DELETE: (p: string, o: object) => Promise<Parameters<typeof unwrap>[0]> };
  const client = createApiClient<Record<string, never>>(
    () => 'tok',
    'http://gw/api/v1',
  ) as unknown as Api;
  const call = (res: () => Response) => client.DELETE('/things/1', { fetch: async () => res() });

  it('treats 204 No Content as success', async () => {
    expect(unwrap(await call(() => new Response(null, { status: 204 })))).toBeUndefined();
  });

  it('throws for an error status with an empty body', async () => {
    const result = await call(() => new Response(null, { status: 502 }));
    expect(() => unwrap(result)).toThrow(ApiError);
    expect(() => unwrap(result)).toThrow(expect.objectContaining({ httpStatus: 502 }));
  });

  it('takes the correlation id from the response header when the body has none', async () => {
    const result = await call(
      () => new Response('gateway down', { status: 502, headers: { 'X-Correlation-Id': 'hdr-1' } }),
    );
    expect(errorCorrelationId(captured(result))).toBe('hdr-1');
  });

  it('prefers the correlation id of the problem body', async () => {
    const result = await call(
      () =>
        new Response(
          JSON.stringify({ status: 409, code: 'DUPLICATE_SKU', correlationId: 'body-1' }),
          {
            status: 409,
            headers: { 'content-type': 'application/problem+json', 'X-Correlation-Id': 'hdr-1' },
          },
        ),
    );
    expect(errorCorrelationId(captured(result))).toBe('body-1');
  });

  function captured(result: Parameters<typeof unwrap>[0]): unknown {
    try {
      unwrap(result);
    } catch (e) {
      return e;
    }
    return undefined;
  }
});

describe('problem messages', () => {
  it('maps every generic code from api-conventions to a message', () => {
    const codes = [
      'VALIDATION_FAILED',
      'MALFORMED_REQUEST',
      'UNAUTHENTICATED',
      'ACCESS_DENIED',
      'RESOURCE_NOT_FOUND',
      'CONCURRENT_MODIFICATION',
      'INVALID_STATE_TRANSITION',
      'IDEMPOTENCY_KEY_REUSED',
      'IDEMPOTENCY_KEY_IN_PROGRESS',
      'RATE_LIMITED',
      'INTERNAL_ERROR',
      'SERVICE_UNAVAILABLE',
    ];
    for (const code of codes) {
      expect(problemMessage({ code, status: 400 })).not.toBe(GENERIC_ERROR_MESSAGE);
    }
  });

  it('has a message for every domain code of the service documents', () => {
    const codes = [
      'WAREHOUSE_INACTIVE',
      'INVALID_LOCATION',
      'PRODUCT_INACTIVE',
      'PRODUCT_NOT_FOUND',
      'DUPLICATE_PRODUCT_LINE',
      'CANCELLATION_NOT_ALLOWED',
      'RESERVED_STOCK_PROTECTED',
      'PICK_MISMATCH',
      'NEGATIVE_STOCK_NOT_ALLOWED',
      'INVALID_ATTACHMENT',
      'TOO_MANY_ATTACHMENTS',
      'ATTACHMENT_LINKED',
      'RETURN_RECIPIENT_REQUIRED',
      'UNKNOWN_UNIT_BARCODE',
      'TOO_MANY_UNITS',
      'REJECTION_NOTE_REQUIRED',
      'TRACKING_NUMBER_REQUIRED',
      'QUARANTINE_LOCATION_REQUIRED',
      'UNIT_WAREHOUSE_MISMATCH',
      'PUT_AWAY_EXCEEDS_ACCEPTED',
      'NO_RECEIVING_WAREHOUSE',
      'DEFAULT_WAREHOUSE_REQUIRED',
      'DUPLICATE_WAREHOUSE_CODE',
      'ABSENCE_OVERLAPS',
      'INSPECTION_QUANTITY_MISMATCH',
      'ASSIGNEE_NOT_IN_WAREHOUSE',
      'ASSIGNEE_INACTIVE',
      'LOT_NOT_AWAITING_DISPOSAL',
      'QUARANTINE_DECISION_ALREADY_MADE',
      'EXPECTED_ARRIVAL_DATE_REQUIRED',
      'APPLICATION_NOT_PENDING',
      'APPLICATION_ALREADY_PENDING',
      'ALREADY_A_SELLER',
      'SELLER_ID_REQUIRED',
      'REJECTION_REASON_REQUIRED',
      'ORDER_NOT_ON_HOLD',
      'DAMAGE_REASON_REQUIRED',
      'COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED',
      'NOT_IN_SINGLE_WAREHOUSE',
    ];
    for (const code of codes) {
      expect(problemMessage({ code, status: 422 }), code).not.toBe(problemMessage({ status: 422 }));
    }
  });

  it('uses a neutral text for an unknown 422 (also for actions without a form)', () => {
    expect(problemMessage({ code: 'SOMETHING_NEW', status: 422 })).not.toMatch(/form/i);
  });

  it('does not say a location with stock is only blocked from deactivation (TL-26 type change)', () => {
    expect(problemMessage({ code: 'LOCATION_NOT_EMPTY', status: 409 })).not.toMatch(/deactivat/);
  });

  it('prefers the code over the status', () => {
    expect(problemMessage({ code: 'INSUFFICIENT_STOCK', status: 422 })).toMatch(/stock/);
  });

  it('falls back to the status for unknown codes', () => {
    expect(problemMessage({ code: 'SOMETHING_NEW', status: 404 })).toMatch(/could not find/);
    expect(problemMessage({ code: 'SOMETHING_NEW', status: 502 })).toMatch(/our side/);
    expect(problemMessage({ code: 'SOMETHING_NEW', status: 418 })).toBe(GENERIC_ERROR_MESSAGE);
    expect(problemMessage(undefined)).toBe(GENERIC_ERROR_MESSAGE);
  });

  it('never shows the server detail text', () => {
    expect(problemMessage({ code: 'X', status: 500, detail: 'SELECT * FROM' })).not.toMatch(
      /SELECT/,
    );
  });

  it('describes thrown values', () => {
    expect(errorMessage(new ApiError({ code: 'ACCESS_DENIED' }, 403))).toMatch(/permission/);
    expect(errorMessage(new ApiError(undefined, 429))).toMatch(/Too many/);
    expect(errorMessage(validation)).toMatch(/not valid/);
    expect(errorMessage(new TypeError('Failed to fetch'))).toBe(NETWORK_ERROR_MESSAGE);
    expect(errorMessage('weird')).toBe(GENERIC_ERROR_MESSAGE);
  });

  it('exposes the correlation id', () => {
    expect(errorCorrelationId(new ApiError({ correlationId: 'c1' }))).toBe('c1');
    expect(errorCorrelationId(validation)).toBe('abc123');
    expect(errorCorrelationId(new Error('x'))).toBeUndefined();
  });
});

describe('problem to form mapping', () => {
  it('converts JSON paths to form paths', () => {
    expect(toFormPath('lines[0].items[12].qty')).toBe('lines.0.items.12.qty');
  });

  const known = ['sku', 'lines.*.quantity'];

  it('maps errors[] to field errors, using the code message when the server sent none', () => {
    const { fieldErrors, unmapped } = mapProblemErrors(validation, known);
    expect(fieldErrors['lines.0.quantity']).toBe('must be at most 3');
    expect(fieldErrors.sku).toBe('This value is not valid.');
    expect(unmapped).toEqual([]);
  });

  it('matches array fields by pattern and by predicate', () => {
    const body = {
      status: 422,
      code: 'VALIDATION_FAILED',
      errors: [{ field: 'lines[12].qty', message: 'm' }],
    };
    expect(mapProblemErrors(body, ['lines.*.qty']).fieldErrors).toEqual({ 'lines.12.qty': 'm' });
    expect(mapProblemErrors(body, (p) => p.startsWith('lines.')).fieldErrors).toEqual({
      'lines.12.qty': 'm',
    });
    expect(mapProblemErrors(body, ['lines.qty']).unmapped).toEqual(['lines[12].qty: m']);
  });

  it('reports errors of unknown fields with their field name and keeps the first error per field', () => {
    const { fieldErrors, unmapped } = mapProblemErrors(
      {
        status: 400,
        code: 'VALIDATION_FAILED',
        errors: [
          { field: 'Idempotency-Key', message: 'required' },
          { field: 'name', message: 'first' },
          { field: 'name', message: 'second' },
        ],
      },
      ['name'],
    );
    expect(fieldErrors).toEqual({ name: 'first' });
    expect(unmapped).toEqual(['Idempotency-Key: required']);
  });

  it('applies the errors to a form', () => {
    const form = { setErrors: vi.fn() };
    const unmapped = applyProblemToForm(form, validation, ['sku']);
    expect(form.setErrors).toHaveBeenCalledWith({ sku: 'This value is not valid.' });
    expect(unmapped).toEqual(['lines[0].quantity: must be at most 3']);
  });

  it('shows the friendly message of a problem without errors[] (e.g. 409 DUPLICATE_SKU)', () => {
    const form = { setErrors: vi.fn() };
    const unmapped = applyProblemToForm(
      form,
      new ApiError({ status: 409, code: 'DUPLICATE_SKU' }, 409),
      known,
    );
    expect(unmapped).toEqual(['A product with this SKU already exists.']);
    expect(form.setErrors).toHaveBeenCalledWith({});
  });

  it('shows a message for network failures and unknown errors', () => {
    const form = { setErrors: vi.fn() };
    expect(applyProblemToForm(form, new TypeError('Failed to fetch'), known)).toEqual([
      NETWORK_ERROR_MESSAGE,
    ]);
    expect(applyProblemToForm(form, new ApiError(undefined, 502), known)).toHaveLength(1);
    expect(applyProblemToForm(form, 'weird', known)).toEqual([GENERIC_ERROR_MESSAGE]);
  });

  it('adds the message of a domain code next to its field errors', () => {
    const unmapped = applyProblemToForm(
      { setErrors: vi.fn() },
      {
        status: 422,
        code: 'INSUFFICIENT_STOCK',
        errors: [{ field: 'lines[0].quantity', code: 'X' }],
      },
      known,
    );
    expect(unmapped).toEqual(['There is not enough available stock for this request.']);
  });
});
