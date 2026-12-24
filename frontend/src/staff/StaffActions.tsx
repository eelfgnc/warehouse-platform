import { Alert, Anchor, Button, Group, Modal, Stack, Text } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { notifications } from '@mantine/notifications';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { codeOf, isUnconfirmed } from '../inbound/outcome';
import { useResetPassword, useRetryStaffProvisioning, useSetStaffActive } from './api';
import { LeaveGuard } from './LeaveGuard';
import { OneTimePasswordDialog } from './OneTimePasswordDialog';
import type { StaffMember } from './types';

interface StaffActionsProps {
  member: StaffMember;
  /** Address of the page of this member. */
  path: string;
}

/** What an admin can do with an account (UC-WAREHOUSE-012 to 016). */
export function StaffActions({ member, path }: StaffActionsProps) {
  const { status } = member;
  return (
    <Group>
      <Button component={Link} to={`${path}/edit`} variant="default">
        Edit
      </Button>
      <Button component={Link} to={`${path}/warehouses`} variant="default">
        Change warehouses
      </Button>
      <PasswordActions member={member} path={path} />
      {/* the dialogs stay mounted: an open one must survive a change of the status */}
      <ActiveAction member={member} active={false} offered={status !== 'INACTIVE'} />
      <ActiveAction member={member} active offered={status === 'INACTIVE'} />
    </Group>
  );
}

/**
 * A request without a known result is repeated under its key, so it is not carried out twice. Once
 * the member has changed, or after an answer, the next request is a new one.
 */
function useAttemptKey() {
  const attempt = useRef({ state: '', key: '' });
  return {
    keyFor: (state: string) => {
      if (attempt.current.state !== state) attempt.current = { state, key: crypto.randomUUID() };
      return attempt.current.key;
    },
    done: () => {
      attempt.current = { state: '', key: '' };
    },
  };
}

function ActionModal({
  opened,
  title,
  busy,
  disabled = false,
  confirmLabel,
  color,
  onConfirm,
  onClose,
  children,
}: {
  opened: boolean;
  title: string;
  busy: boolean;
  disabled?: boolean;
  confirmLabel: string;
  color?: string;
  onConfirm: () => void;
  onClose: () => void;
  children: ReactNode;
}) {
  return (
    <Modal
      opened={opened}
      // while the request runs the dialog stays open, so its result is always shown
      onClose={() => {
        if (!busy) onClose();
      }}
      title={title}
    >
      <Stack>
        {children}
        <Group justify="flex-end">
          <Button variant="default" disabled={busy} onClick={onClose}>
            Close
          </Button>
          <Button color={color} disabled={disabled} loading={busy} onClick={onConfirm}>
            {confirmLabel}
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}

/** UC-WAREHOUSE-014 */
function ActiveAction({
  member,
  active,
  offered,
}: {
  member: StaffMember;
  /** The state the action leads to. */
  active: boolean;
  offered: boolean;
}) {
  const verb = active ? 'Reactivate' : 'Deactivate';
  const past = active ? 'reactivated' : 'deactivated';
  const command = useSetStaffActive(member.id, active);
  const [opened, { open, close }] = useDisclosure();
  // the command carries the version the admin has seen
  const [seen, setSeen] = useState(member.version);
  const { keyFor, done } = useAttemptKey();
  const inFlight = useRef(false);
  // the failed attempt, or someone else, has done it after all
  const already = command.isError && (member.status !== 'INACTIVE') === active;
  const stale = member.version !== seen && !command.isPending && !command.isSuccess;

  const confirm = () => {
    if (inFlight.current) return;
    inFlight.current = true;
    command.mutate(
      { version: seen, key: keyFor(`${seen}`) },
      {
        onSuccess: (saved) => {
          done();
          close();
          notifications.show({ message: `${saved.username} was ${past}.` });
        },
        onSettled: () => {
          inFlight.current = false;
        },
      },
    );
  };

  return (
    <>
      {offered && (
        <Button
          variant={active ? 'filled' : 'outline'}
          color={active ? undefined : 'red'}
          onClick={() => {
            command.reset();
            setSeen(member.version);
            open();
          }}
        >
          {verb}
        </Button>
      )}
      <ActionModal
        opened={opened}
        title={`${verb} ${member.username}`}
        busy={command.isPending}
        disabled={already || stale}
        confirmLabel={`${verb} account`}
        color={active ? undefined : 'red'}
        onConfirm={confirm}
        onClose={close}
      >
        {already && (
          <Alert color="blue" role="alert">
            This account is already {past}. There is nothing left to do.
          </Alert>
        )}
        {!already && command.error && (
          <Alert
            color="red"
            role="alert"
            title={
              isUnconfirmed(command.error)
                ? `We could not confirm that the account was ${past}`
                : `The account was not ${past}`
            }
          >
            {errorMessage(command.error)}
          </Alert>
        )}
        {!already && stale && (
          <Alert color="blue" role="alert">
            This staff member was changed in the meantime. Close this dialog and check the data
            before you try again.
          </Alert>
        )}
        <Text>{effectOf(member, active)}</Text>
      </ActionModal>
    </>
  );
}

function effectOf(member: StaffMember, active: boolean): string {
  if (!active) {
    return 'This person can no longer sign in; a session that is still open ends within 5 minutes. Tasks not yet started are given to someone else. The account is kept and can be reactivated.';
  }
  return member.keycloakUserId
    ? 'This person can sign in again, with access to their warehouses.'
    : 'This person never got a sign-in account. They go back to the status Provisioning; finish the account with "Retry provisioning" afterwards.';
}

type Kind = 'reset' | 'retry';

/** What a dialog was opened for. A repeated request stays the one that was first confirmed. */
interface Opened {
  kind: Kind;
  /** A retry of a member without an account creates it, with a password (UC-WAREHOUSE-016). */
  creates: boolean;
  version: number;
}

const LOST =
  'The password cannot be shown again. Set a new one with "Reset password" on the page of the staff member.';

/**
 * Password reset (UC-WAREHOUSE-015) and provisioning retry (UC-WAREHOUSE-016). The password is held
 * in the state of this component only, until the admin confirms it.
 */
function PasswordActions({ member, path }: StaffActionsProps) {
  const reset = useResetPassword(member.id);
  const retry = useRetryStaffProvisioning(member.id);
  const [dialog, setDialog] = useState<Opened>({ kind: 'reset', creates: false, version: 0 });
  // apart from the rest, which the closing dialog still shows
  const [opened, setOpened] = useState(false);
  const [password, setPassword] = useState<string>();
  /** The request was carried out before, and its password is gone. */
  const [replayed, setReplayed] = useState(false);
  const [busy, setBusy] = useState(false);
  const resetKey = useAttemptKey();
  const retryKey = useAttemptKey();
  const inFlight = useRef(false);
  const passwordAtStake = useRef(false);
  const atRisk = useCallback(() => passwordAtStake.current, []);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const creates = !member.keycloakUserId;
  const canReset = member.status === 'ACTIVE';
  const canRetry = member.status !== 'INACTIVE' || !creates;

  const open = (kind: Kind) => {
    reset.reset();
    retry.reset();
    setReplayed(false);
    setDialog({ kind, creates: kind === 'retry' && creates, version: member.version });
    setOpened(true);
  };
  const close = () => setOpened(false);

  const { kind } = dialog;
  const confirm = async () => {
    if (inFlight.current) return;
    inFlight.current = true;
    const expectsPassword = kind === 'reset' || dialog.creates;
    passwordAtStake.current = expectsPassword;
    setBusy(true);
    setReplayed(false);
    const attempt = kind === 'reset' ? resetKey : retryKey;
    const key = attempt.keyFor(`${dialog.version}`);
    // emptied at once: the mutation cache keeps `takePassword` and with it what it writes to
    const handOver: { password?: string } = {};
    const variables = {
      key,
      takePassword: (value: string) => {
        handOver.password = value;
      },
    };
    try {
      await (kind === 'reset' ? reset.mutateAsync(variables) : retry.mutateAsync(variables));
      attempt.done();
      const received = handOver.password;
      delete handOver.password;
      if (!mounted.current) {
        // the password is dropped here: a notification must not carry it
        notifications.show(
          expectsPassword
            ? {
                color: 'red',
                autoClose: false,
                message: `${member.username}: you left before the one-time password was shown. ${LOST}`,
              }
            : { message: `${member.username}: the account sync was queued.` },
        );
      } else if (received) {
        setPassword(received);
        close();
      } else if (expectsPassword) {
        passwordAtStake.current = false;
        setReplayed(true);
      } else {
        close();
        notifications.show({ message: 'The account sync was queued. It runs in the background.' });
      }
    } catch (error) {
      passwordAtStake.current = false;
      // otherwise the open dialog shows it
      if (!mounted.current) {
        notifications.show({
          color: 'red',
          autoClose: false,
          message: `${member.username}: ${failureOf(kind, error).join(' ')}`,
        });
      }
    } finally {
      inFlight.current = false;
      if (mounted.current) setBusy(false);
    }
  };

  const drop = () => {
    passwordAtStake.current = false;
    setPassword(undefined);
  };

  const error = kind === 'reset' ? reset.error : retry.error;
  const code = codeOf(error);
  // the account that was to be created exists, so this dialog has no password to give any more
  const createdElsewhere = dialog.creates && !creates && !busy && !password;
  const noPassword = replayed || createdElsewhere;

  return (
    <>
      {canReset && (
        <Button variant="default" onClick={() => open('reset')}>
          Reset password
        </Button>
      )}
      {canRetry && (
        <Button
          variant={member.status === 'PROVISIONING' ? 'filled' : 'default'}
          onClick={() => open('retry')}
        >
          Retry provisioning
        </Button>
      )}
      <LeaveGuard
        atRisk={atRisk}
        warning={
          busy
            ? 'The request is still running. If you leave now, you will not see the one-time password.'
            : password
              ? `The one-time password is shown only now. ${LOST}`
              : 'The request has finished. Stay on this page to see its result.'
        }
      />
      <ActionModal
        opened={opened}
        title={kind === 'reset' ? 'Reset password' : 'Retry provisioning'}
        busy={busy}
        // a replayed creation has made the account: there is nothing left to retry
        disabled={kind === 'retry' && noPassword}
        confirmLabel={kind === 'reset' ? 'Set a new password' : 'Confirm'}
        onConfirm={() => void confirm()}
        onClose={close}
      >
        {noPassword && (
          <Alert color="yellow" role="alert" title="No password to show">
            {kind === 'reset'
              ? 'The password was already shown once; reset again to get a new one.'
              : 'The account exists, but its one-time password was in an answer that got lost. Set a new one with "Reset password".'}
          </Alert>
        )}
        {error !== null && !busy && !createdElsewhere && (
          <Alert
            color="red"
            role="alert"
            title={
              isUnconfirmed(error) && code !== 'IDENTITY_PROVIDER_UNAVAILABLE'
                ? 'We could not confirm the request'
                : 'The request failed'
            }
          >
            <Stack gap="xs" align="flex-start">
              {failureOf(kind, error).map((message) => (
                <span key={message}>{message}</span>
              ))}
              {(code === 'USERNAME_TAKEN' || code === 'EMAIL_TAKEN') && (
                <Anchor component={Link} to={`${path}/edit`}>
                  Correct the data
                </Anchor>
              )}
            </Stack>
          </Alert>
        )}
        <Text>
          {kind === 'reset'
            ? 'A new one-time password is set and shown once. The old one stops working and all sessions of this person end.'
            : dialog.creates
              ? 'The sign-in account is created with the current data, and its one-time password is shown once.'
              : 'The data of this account is written to the sign-in service again.'}
        </Text>
      </ActionModal>
      {password && (
        <OneTimePasswordDialog username={member.username} password={password} onConfirm={drop} />
      )}
    </>
  );
}

function failureOf(kind: Kind, error: unknown): string[] {
  const code = codeOf(error);
  const messages = [errorMessage(error)];
  // the service answers 503 also when the password was changed but the sessions could not be ended
  if (kind === 'reset' && isUnconfirmed(error)) {
    messages.push(
      'The password may have been changed all the same. Reset it again to get one you can hand over.',
    );
  } else if (code === 'IDENTITY_PROVIDER_UNAVAILABLE') {
    messages.push('The account is not finished yet. You can safely try again.');
  } else if (code === 'CONCURRENT_MODIFICATION') {
    return ['The account is being created or was changed just now. Wait a moment and try again.'];
  } else if (isUnconfirmed(error)) {
    messages.push('You can safely try again.');
  }
  return messages;
}
