import { ApiError, parseProblem, type ProblemDetails } from './problem';

/**
 * User-facing English messages per problem `code`. Generic codes are from api-conventions
 * section 5; domain codes from the service definitions in architecture/services. Unknown codes
 * fall back to the HTTP status (see problemMessage).
 */
const MESSAGES = {
  VALIDATION_FAILED: 'Some of the entered values are not valid. Please check your input.',
  MALFORMED_REQUEST: 'The request could not be understood. Please reload the page and try again.',
  UNAUTHENTICATED: 'Your session has expired. Please sign in again.',
  ACCESS_DENIED: 'You do not have permission to do this.',
  RESOURCE_NOT_FOUND: 'We could not find what you were looking for. It may have been removed.',
  CONCURRENT_MODIFICATION:
    'Someone else changed this record in the meantime. Reload it and try again.',
  INVALID_STATE_TRANSITION: 'This action is not possible in the current state.',
  IDEMPOTENCY_KEY_REUSED:
    'This request was already sent with different content. Please start over.',
  IDEMPOTENCY_KEY_IN_PROGRESS: 'This request is still being processed. Please wait a moment.',
  RATE_LIMITED: 'Too many requests. Please wait a moment and try again.',
  INTERNAL_ERROR: 'Something went wrong on our side. Please try again later.',
  SERVICE_UNAVAILABLE: 'The service is temporarily unavailable. Please try again in a moment.',
  FILE_TOO_LARGE: 'The file is too large.',
  UNSUPPORTED_MEDIA_TYPE: 'This file type is not allowed.',
  INSUFFICIENT_STOCK: 'There is not enough available stock for this request.',
  DUPLICATE_SKU: 'A product with this SKU already exists.',
  TRACKING_MODE_LOCKED: 'The tracking mode can no longer be changed for this product.',
  TASK_NOT_ASSIGNED_TO_CALLER: 'This task is not assigned to you.',
  TASK_ALREADY_STARTED: 'This task has already been started.',
  LOCATION_NOT_EMPTY:
    'This location still holds stock. Move the stock to another location first, then try again.',
  DUPLICATE_LOCATION_CODE: 'A location with this code already exists.',
  EMAIL_TAKEN: 'This e-mail address is already in use.',
  USERNAME_TAKEN: 'This username is already in use.',
  WAREHOUSE_INACTIVE: 'This warehouse is deactivated, so this action is not possible.',
  DEFAULT_WAREHOUSE_REQUIRED:
    'The default warehouse for inbound shipments cannot be deactivated. Make another warehouse the default first.',
  DUPLICATE_WAREHOUSE_CODE: 'A warehouse with this code already exists.',
  NO_RECEIVING_WAREHOUSE: 'No receiving address is currently available. Please try again later.',
  INVALID_LOCATION: 'The selected location cannot be used for this action.',
  QUARANTINE_LOCATION_REQUIRED: 'Select an active quarantine location in the same warehouse.',
  PRODUCT_INACTIVE: 'A selected product is no longer active.',
  PRODUCT_NOT_FOUND: 'A selected product could not be found.',
  DUPLICATE_PRODUCT_LINE: 'The same product appears on more than one line.',
  TOO_MANY_UNITS: 'A serialized line can hold at most 2,000 units.',
  EXPECTED_ARRIVAL_DATE_REQUIRED: 'Enter the expected arrival date.',
  INSPECTION_QUANTITY_MISMATCH:
    'Accepted and rejected quantities must add up to the received quantity.',
  REJECTION_NOTE_REQUIRED: 'Add a note: it is required for this reason.',
  PUT_AWAY_EXCEEDS_ACCEPTED: 'The quantity is larger than what is left to put away.',
  UNKNOWN_UNIT_BARCODE: 'This barcode does not belong to an item that can be handled here.',
  UNIT_WAREHOUSE_MISMATCH:
    'This unit can only be found again in the warehouse where it was written off.',
  NEGATIVE_STOCK_NOT_ALLOWED: 'The quantity is larger than the stock on hand.',
  RESERVED_STOCK_PROTECTED: 'This would use stock that is reserved for orders.',
  DAMAGE_REASON_REQUIRED: 'Select a damage reason.',
  COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED:
    'A count correction is only possible for quantity-tracked products.',
  NOT_IN_SINGLE_WAREHOUSE: 'These items cannot be shipped together.',
  QUARANTINE_DECISION_ALREADY_MADE: 'A decision has already been made for this quarantine lot.',
  LOT_NOT_AWAITING_DISPOSAL: 'This quarantine lot is not waiting for disposal.',
  RETURN_RECIPIENT_REQUIRED: 'Enter the complete recipient for the return.',
  CANCELLATION_NOT_ALLOWED: 'This order cannot be cancelled in its current state.',
  ORDER_NOT_ON_HOLD: 'This order is not on hold.',
  PICK_MISMATCH: 'The picked item or quantity does not match the order.',
  TRACKING_NUMBER_REQUIRED: 'Enter the tracking number.',
  INVALID_ATTACHMENT: 'An attachment is invalid or no longer available.',
  TOO_MANY_ATTACHMENTS: 'Too many attachments (at most 10).',
  ATTACHMENT_LINKED: 'This attachment is already in use and cannot be deleted.',
  SELLER_ID_REQUIRED: 'Select a seller.',
  ASSIGNEE_INACTIVE: 'The selected person is not active.',
  ASSIGNEE_NOT_IN_WAREHOUSE: 'The selected person does not work in this warehouse.',
  ABSENCE_OVERLAPS: 'This absence overlaps another absence of the same person.',
  ALREADY_A_SELLER: 'This account is already a seller.',
  APPLICATION_ALREADY_PENDING: 'There is already a pending seller application.',
  APPLICATION_NOT_PENDING: 'This application has already been decided.',
  REJECTION_REASON_REQUIRED: 'Enter a reason for the rejection.',
  IDENTITY_PROVIDER_UNAVAILABLE: 'The sign-in service is unavailable. Please try again later.',
} as const satisfies Record<string, string>;

const STATUS_MESSAGES: Readonly<Record<number, string>> = {
  400: 'The request was not valid. Please check your input.',
  401: MESSAGES.UNAUTHENTICATED,
  403: MESSAGES.ACCESS_DENIED,
  404: MESSAGES.RESOURCE_NOT_FOUND,
  409: 'This action conflicts with the current state. Reload and try again.',
  422: 'The request could not be processed. Please check your input and try again.',
  429: MESSAGES.RATE_LIMITED,
  503: MESSAGES.SERVICE_UNAVAILABLE,
};

export const GENERIC_ERROR_MESSAGE = 'Something went wrong. Please try again.';
export const NETWORK_ERROR_MESSAGE =
  'We could not reach the server. Check your connection and try again.';

export function messageForCode(code: string | undefined): string | undefined {
  return code ? (MESSAGES as Readonly<Record<string, string | undefined>>)[code] : undefined;
}

/** Friendly message for a problem: by code, else by HTTP status, else generic. */
export function problemMessage(problem: ProblemDetails | undefined): string {
  const byCode = messageForCode(problem?.code);
  if (byCode) return byCode;
  const status = problem?.status;
  if (status === undefined) return GENERIC_ERROR_MESSAGE;
  return (
    STATUS_MESSAGES[status] ?? (status >= 500 ? MESSAGES.INTERNAL_ERROR : GENERIC_ERROR_MESSAGE)
  );
}

/** Message for any thrown value: ApiError, problem body, network failure or something unknown. */
export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    return problemMessage(error.problem ?? { status: error.httpStatus });
  }
  const problem = parseProblem(error);
  if (problem) return problemMessage(problem);
  if (error instanceof TypeError) return NETWORK_ERROR_MESSAGE;
  return GENERIC_ERROR_MESSAGE;
}

/** The correlation id to show in bug reports (api-conventions section 9), if the error carries one. */
export function errorCorrelationId(error: unknown): string | undefined {
  if (error instanceof ApiError) return error.correlationId;
  return parseProblem(error)?.correlationId;
}
