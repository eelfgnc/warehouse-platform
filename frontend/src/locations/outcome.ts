export { codeOf, isUnconfirmed } from '../inbound/outcome';

/** Replaces the general text, which blames someone else: it may be the user's own earlier attempt. */
export const CHANGED_MESSAGE =
  'This location was changed in the meantime, possibly by an earlier attempt of yours. Reload it and check it.';

/** What a user can do about `LOCATION_NOT_EMPTY`, beyond the general message (PO-9, TL-34). */
export const NOT_EMPTY_HINT =
  'A stock move takes unreserved stock to another active storage location of the same warehouse. Reserved stock leaves when its order is picked or cancelled, quarantined goods by disposal or return.';

/** The service answers 503 when it cannot check the stock; the gateway does so for a lost answer too. */
export const STOCK_CHECK_HINT =
  'If the stock of the location could not be checked, nothing was changed.';
