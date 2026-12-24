import { Alert, Button, Group, Stack, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { mapProblemErrors } from '../api/problemForm';
import { errorMessage } from '../api/problemMessages';
import { EmptyState } from '../components/EmptyState';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { codeOf, isUnconfirmed } from '../inbound/outcome';
import { useWarehouses } from '../warehouses/api';
import { useCreateStaffMember } from './api';
import { LeaveGuard } from './LeaveGuard';
import { OneTimePasswordDialog } from './OneTimePasswordDialog';
import { ADMIN_STAFF_PATH } from './paths';
import { StaffForm, type StaffFailure } from './StaffForm';
import type { CreatedStaff, StaffInput } from './types';

const WAREHOUSE_SORT = ['code,asc'];
const FIELDS = ['firstName', 'lastName', 'username', 'email', 'role', 'warehouseIds'];
const lookup = (text: string) => `${ADMIN_STAFF_PATH}?q=${encodeURIComponent(text)}`;

type Result =
  | { kind: 'password'; member: CreatedStaff; password: string }
  /** The account exists, but the answer that carried the password was lost. */
  | { kind: 'replay'; member: CreatedStaff }
  /** `503`: the member was saved, the account in the sign-in service was not finished. */
  | { kind: 'provisioning'; username: string }
  /** The password was confirmed and dropped; the page is being left. */
  | { kind: 'closed' };

const LEFT_PASSWORD =
  'The password cannot be shown again, and setting a new one is not available in this application yet.';

/** UC-WAREHOUSE-010 */
export function StaffCreatePage() {
  const navigate = useNavigate();
  const client = useQueryClient();
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const create = useCreateStaffMember();
  const [result, setResult] = useState<Result>();
  const [failure, setFailure] = useState<StaffFailure>();
  const [saving, setSaving] = useState(false);
  // Sending the same content again (e.g. after a lost answer) must not create a second account.
  const keys = useRef(new Map<string, string>());
  const inFlight = useRef(false);
  const shown = useRef(false);
  const atRisk = useCallback(() => inFlight.current || shown.current, []);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const submit = async (input: StaffInput): Promise<Record<string, string>> => {
    if (inFlight.current) return {};
    inFlight.current = true;
    setSaving(true);
    setFailure(undefined);
    const content = JSON.stringify(input);
    const key = keys.current.get(content) ?? crypto.randomUUID();
    keys.current.set(content, key);
    // emptied at once: the mutation cache keeps `takePassword` and with it what it writes to
    const handOver: { password?: string } = {};
    try {
      const member = await create.mutateAsync({
        input,
        key,
        takePassword: (value) => {
          handOver.password = value;
        },
      });
      const { password } = handOver;
      delete handOver.password;
      if (!mounted.current) {
        // the password is dropped here: a notification must not carry it
        notifications.show({
          color: 'red',
          autoClose: false,
          message: `The account ${member.username} was created, but you left before its one-time password was shown. ${LEFT_PASSWORD}`,
        });
      } else if (password) {
        shown.current = true;
        setResult({ kind: 'password', member, password });
      } else {
        setResult({ kind: 'replay', member });
      }
      return {};
    } catch (error) {
      const code = codeOf(error);
      const unfinished = code === 'IDENTITY_PROVIDER_UNAVAILABLE';
      const unconfirmed = !unfinished && isUnconfirmed(error);
      if (!mounted.current) {
        // the form is gone, so it cannot show the failure
        const outcome = unfinished
          ? 'The staff member was saved, but the sign-in account is not finished.'
          : unconfirmed
            ? `We could not confirm that the account was created. ${errorMessage(error)}`
            : `The account was not created. ${errorMessage(error)}`;
        notifications.show({
          color: 'red',
          autoClose: false,
          message: `${input.username}: ${outcome}`,
        });
        return {};
      }
      if (unfinished) {
        setResult({ kind: 'provisioning', username: input.username });
        return {};
      }
      // the list of warehouses on the screen is outdated
      if (code === 'WAREHOUSE_INACTIVE' || code === 'RESOURCE_NOT_FOUND') {
        void client.invalidateQueries({ queryKey: ['warehouses'] });
      }
      const { fieldErrors, unmapped } = mapProblemErrors(error, FIELDS);
      const taken =
        code === 'USERNAME_TAKEN' ? 'username' : code === 'EMAIL_TAKEN' ? 'email' : undefined;
      if (taken) fieldErrors[taken] = errorMessage(error);
      const messages = [...unmapped];
      if (taken) {
        messages.push(
          'This person may have been saved all the same, by this or an earlier attempt. If the staff list shows them with the status Provisioning, trying again cannot finish that account, and correcting it is not available in this application yet.',
        );
      }
      if (unconfirmed) {
        messages.push(
          'Trying again without changing anything does not create a second account. If it was already created, its password cannot be shown again.',
        );
      }
      if (messages.length > 0) {
        setFailure({
          title: unconfirmed
            ? 'We could not confirm that the account was created'
            : 'The account was not created',
          messages,
          lookup: taken || unconfirmed ? lookup(input[taken ?? 'username']) : undefined,
        });
      }
      return fieldErrors;
    } finally {
      inFlight.current = false;
      if (mounted.current) setSaving(false);
    }
  };

  const confirm = (member: CreatedStaff) => {
    shown.current = false;
    // drops the password before the page is left
    setResult({ kind: 'closed' });
    void navigate(`${ADMIN_STAFF_PATH}/${member.id}`, { replace: true });
  };

  return (
    <Stack>
      <Title order={2}>Create staff member</Title>
      <LeaveGuard
        atRisk={atRisk}
        warning={
          saving
            ? 'The account is still being created. If you leave now, you will not see its one-time password.'
            : result?.kind === 'password'
              ? `The one-time password is shown only now. ${LEFT_PASSWORD}`
              : 'The request has finished. Stay on this page to see its result.'
        }
      />
      {result ? <Outcome result={result} onConfirm={confirm} /> : renderForm()}
    </Stack>
  );

  function renderForm() {
    const active = warehouses.data?.filter((w) => w.active);
    if (!active) {
      return warehouses.error ? (
        <ErrorState
          message={errorMessage(warehouses.error)}
          onRetry={() => void warehouses.refetch()}
        />
      ) : (
        <LoadingState />
      );
    }
    if (active.length === 0) {
      return (
        <EmptyState
          title="No active warehouse"
          description="A staff member needs at least one active warehouse."
          action={
            <Button component={Link} to="/admin/warehouses">
              Go to warehouses
            </Button>
          }
        />
      );
    }
    return (
      <StaffForm
        warehouses={active.map((w) => ({ value: w.id, label: `${w.code} - ${w.name}` }))}
        cancelTo={ADMIN_STAFF_PATH}
        saving={saving}
        failure={failure}
        onSubmit={submit}
      />
    );
  }
}

function Outcome({
  result,
  onConfirm,
}: {
  result: Result;
  onConfirm: (member: CreatedStaff) => void;
}) {
  switch (result.kind) {
    case 'password':
      return (
        <OneTimePasswordDialog
          username={result.member.username}
          password={result.password}
          onConfirm={() => onConfirm(result.member)}
        />
      );
    case 'replay':
      return (
        <Stack align="flex-start" maw={720}>
          <Alert color="yellow" role="alert" title="The account exists, without a password to show">
            An earlier attempt had already created the account {result.member.username}. Its
            one-time password was in the answer that got lost and cannot be shown again. The person
            cannot sign in until a new password is set with &quot;reset password&quot;, which is not
            available in this application yet. Do not create a second account for them.
          </Alert>
          <Group>
            <Button component={Link} to={`${ADMIN_STAFF_PATH}/${result.member.id}`}>
              View staff member
            </Button>
          </Group>
        </Stack>
      );
    case 'provisioning':
      return (
        <Stack align="flex-start" maw={720}>
          <Alert color="yellow" role="alert" title="The staff member was saved, but cannot sign in">
            The sign-in service is unavailable, so the account of {result.username} is not finished:
            the staff member has the status Provisioning and there is no password yet. Do not create
            them again, the username would be reported as taken. The account has to be finished with
            &quot;retry provisioning&quot;, which is not available in this application yet.
          </Alert>
          <Button component={Link} to={lookup(result.username)}>
            Show in the staff list
          </Button>
        </Stack>
      );
    case 'closed':
      return null;
  }
}
