import { ApiError, parseProblem } from './problem';
import { errorMessage, messageForCode, problemMessage } from './problemMessages';

/** Converts a server JSON path (`lines[0].quantity`) to a @mantine/form path (`lines.0.quantity`). */
export function toFormPath(field: string): string {
  return field.replace(/\[(\d+)\]/g, '.$1');
}

/**
 * The form fields a problem may be assigned to: exact @mantine/form paths, paths with `*` for one
 * segment such as an array index (`lines.*.quantity`), or a predicate.
 */
export type KnownFields = readonly string[] | ((path: string) => boolean);

function matcher(known: KnownFields): (path: string) => boolean {
  if (typeof known === 'function') return known;
  const patterns = known.map(
    (p) =>
      new RegExp(
        `^${p
          .split('*')
          .map((part) => part.replace(/[.+?^${}()|[\]\\]/g, '\\$&'))
          .join('[^.]+')}$`,
      ),
  );
  return (path) => patterns.some((re) => re.test(path));
}

export interface MappedProblemErrors {
  /** Errors for form fields, keyed by @mantine/form path. */
  fieldErrors: Record<string, string>;
  /** Messages for everything that does not belong to a known field; show them as a form-level alert. */
  unmapped: string[];
}

/**
 * Maps the failure of a request onto form fields. `errors[]` entries for known fields become field
 * errors; entries for other fields (e.g. the `Idempotency-Key` header) are listed in `unmapped`
 * with their field name. The friendly message of the problem is added to `unmapped` when there is
 * no `errors[]`, when the problem has a domain `code` other than `VALIDATION_FAILED`, and for
 * anything that is not a problem document (network failure, unknown error).
 */
export function mapProblemErrors(error: unknown, knownFields: KnownFields): MappedProblemErrors {
  const problem = error instanceof ApiError ? error.problem : parseProblem(error);
  const fieldErrors: Record<string, string> = {};
  const unmapped: string[] = [];
  if (!problem) return { fieldErrors, unmapped: [errorMessage(error)] };

  const isKnown = matcher(knownFields);
  for (const e of problem.errors ?? []) {
    const path = toFormPath(e.field);
    const message = e.message ?? messageForCode(e.code) ?? 'This value is not valid.';
    if (!isKnown(path)) {
      unmapped.push(`${e.field}: ${message}`);
    } else if (!(path in fieldErrors)) {
      fieldErrors[path] = message;
    }
  }
  const hasDomainCode = problem.code !== undefined && problem.code !== 'VALIDATION_FAILED';
  if (!problem.errors || hasDomainCode) unmapped.unshift(problemMessage(problem));
  return { fieldErrors, unmapped };
}

/** Minimal slice of @mantine/form's form object. */
interface ErrorSettableForm {
  setErrors: (errors: Record<string, string>) => void;
}

/**
 * Handles any failed submit: sets the field errors on the form and returns the messages to show as
 * a form-level alert. It is empty only when every error was assigned to a field, so the user
 * always sees why a submit failed.
 */
export function applyProblemToForm(
  form: ErrorSettableForm,
  error: unknown,
  knownFields: KnownFields,
): string[] {
  const { fieldErrors, unmapped } = mapProblemErrors(error, knownFields);
  form.setErrors(fieldErrors);
  return unmapped;
}
