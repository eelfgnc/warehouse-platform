import type { UseFormReturnType } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { ApiError } from '../api/problem';
import { applyProblemToForm } from '../api/problemForm';
import { useIsMounted } from '../inbound/formHelpers';
import type { Attempt } from './packShipApi';
import type { StaffOrder } from './staffTypes';

const CHANGED =
  'The order was updated in the meantime. Everything you entered is kept: check it and confirm again.';

interface Options<Input, Values> {
  form: UseFormReturnType<Values>;
  /** The form fields that `errors[]` of the server may name. */
  fields: readonly string[];
  send: (attempt: Attempt<Input>) => Promise<StaffOrder>;
  /** Where to go once the change is recorded. */
  next: string;
  done: (order: StaffOrder) => string;
  /** `unconfirmed`: the request may have been recorded all the same. */
  onFailure?: (error: unknown, input: Input, unconfirmed: boolean) => void;
}

/**
 * Sending a step of an order: one request at a time, and an attempt whose answer was lost can be sent
 * again with the same `Idempotency-Key`, so that it is not recorded twice.
 */
export function useOrderCommand<Input, Values>({
  form,
  fields,
  send,
  next,
  done,
  onFailure,
}: Options<Input, Values>) {
  const navigate = useNavigate();
  const mounted = useIsMounted();
  const [failure, setFailure] = useState<string[]>();
  /** Sent without an answer that tells whether it was recorded. */
  const [unconfirmed, setUnconfirmed] = useState<Attempt<Input>>();
  const [saving, setSaving] = useState(false);
  // the loading state of the button alone does not stop a second tap
  const inFlight = useRef(false);
  const completed = useRef(false);

  const run = async (attempt: Attempt<Input>) => {
    if (inFlight.current || completed.current) return;
    inFlight.current = true;
    setSaving(true);
    setFailure(undefined);
    try {
      const order = await send(attempt);
      completed.current = true;
      notifications.show({ message: done(order) });
      // whoever has left the page while it was saving stays where they are
      if (mounted.current) void navigate(next, { replace: true });
    } catch (error) {
      const status = error instanceof ApiError ? error.httpStatus : undefined;
      // a refused sign-in or rate limit says nothing about the attempt before
      const unknown =
        isUnconfirmed(error) || (attempt === unconfirmed && (status === 401 || status === 429));
      setUnconfirmed(unknown ? attempt : undefined);
      onFailure?.(error, attempt.input, unknown);
      const messages = applyProblemToForm(form, error, fields);
      setFailure(codeOf(error) === 'CONCURRENT_MODIFICATION' ? [CHANGED] : messages);
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  const forget = () => {
    setUnconfirmed(undefined);
    setFailure(undefined);
  };

  return {
    saving,
    unconfirmed: unconfirmed !== undefined,
    failure,
    /** Whether leaving the page loses nothing that is not recorded. */
    isCompleted: () => completed.current,
    clearFailure: () => setFailure(undefined),
    /** Every new submit is its own request, also with the same content as the one before. */
    submit: (input: Input) => void run({ input, key: crypto.randomUUID() }),
    resend: () => {
      if (unconfirmed) void run(unconfirmed);
    },
    forget,
  };
}

/** What of a command does not depend on what is sent. */
export type OrderCommand = Pick<
  ReturnType<typeof useOrderCommand>,
  'saving' | 'unconfirmed' | 'failure' | 'resend' | 'forget'
>;
