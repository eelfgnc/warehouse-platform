/** RFC 9457 problem details as used by every service (api-conventions section 5). */
export interface FieldProblem {
  /** JSON path of the offending field, e.g. `lines[0].quantity`. */
  field: string;
  code?: string;
  message?: string;
}

export interface ProblemDetails {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  /** Stable, UPPER_SNAKE_CASE; clients switch on this, never on `detail`. */
  code?: string;
  correlationId?: string;
  errors?: FieldProblem[];
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

const str = (v: unknown): string | undefined => (typeof v === 'string' ? v : undefined);

/** Extracts problem details from an error body (e.g. the `error` of openapi-fetch); tolerates unknown fields. */
export function parseProblem(body: unknown): ProblemDetails | undefined {
  if (!isRecord(body)) return undefined;
  const errors: FieldProblem[] = [];
  if (Array.isArray(body.errors)) {
    for (const e of body.errors) {
      if (isRecord(e) && typeof e.field === 'string') {
        errors.push({ field: e.field, code: str(e.code), message: str(e.message) });
      }
    }
  }
  const status = typeof body.status === 'number' ? body.status : undefined;
  const problem: ProblemDetails = {
    type: str(body.type),
    title: str(body.title),
    status,
    detail: str(body.detail),
    code: str(body.code),
    correlationId: str(body.correlationId),
    errors: errors.length > 0 ? errors : undefined,
  };
  return problem.code || problem.status || problem.title ? problem : undefined;
}

/** Thrown by query functions so TanStack Query surfaces the problem details of a failed call. */
export class ApiError extends Error {
  readonly problem: ProblemDetails | undefined;
  readonly httpStatus: number | undefined;
  /** From the problem body, else from the `X-Correlation-Id` response header (api-conventions section 9). */
  readonly correlationId: string | undefined;

  constructor(problem: ProblemDetails | undefined, httpStatus?: number, correlationId?: string) {
    super(problem?.title ?? 'Request failed');
    this.name = 'ApiError';
    this.problem = problem;
    this.httpStatus = httpStatus ?? problem?.status;
    this.correlationId = problem?.correlationId ?? correlationId;
  }
}

/**
 * Unwraps an openapi-fetch result: returns the data or throws an ApiError. Success is decided by
 * the HTTP status, not by `data`: a `204 No Content` (e.g. DELETE) succeeds and returns `undefined`.
 */
export function unwrap<T>(result: { data?: T; error?: unknown; response: Response }): T {
  const { response } = result;
  if (!response.ok || result.error !== undefined) {
    throw new ApiError(
      parseProblem(result.error),
      response.status,
      response.headers.get('X-Correlation-Id') ?? undefined,
    );
  }
  return result.data as T;
}
