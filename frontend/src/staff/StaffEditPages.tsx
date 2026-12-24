import { Alert, Button, Fieldset, Group, MultiSelect, Stack, Text, Title } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { mapProblemErrors } from '../api/problemForm';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { codeOf, isUnconfirmed } from '../inbound/outcome';
import { useWarehouses } from '../warehouses/api';
import { useReplaceStaffWarehouses, useStaffMember, useUpdateStaffMember } from './api';
import { STAFF_FIELD_RULES } from './fieldRules';
import { ADMIN_STAFF_PATH } from './paths';
import { StaffFields } from './StaffFields';
import type { StaffMember, StaffRole } from './types';

const WAREHOUSE_SORT = ['code,asc'];
const FIELDS = ['firstName', 'lastName', 'username', 'email', 'role'];

/** The general text blames someone else, and a running creation answers with the same code. */
const CHANGED_MESSAGE =
  'This staff member was changed in the meantime, possibly by an earlier attempt of yours, or their account is being created right now. Reload the data and check it.';

/** UC-WAREHOUSE-012 */
export function StaffEditPage() {
  return (
    <OpenedMember title="Edit staff member">
      {(member, reload) => <DataForm member={member} onReload={reload} />}
    </OpenedMember>
  );
}

/** UC-WAREHOUSE-013 */
export function StaffWarehousesPage() {
  return (
    <OpenedMember title="Change warehouses">
      {(member, reload) => <WarehousesForm member={member} onReload={reload} />}
    </OpenedMember>
  );
}

function OpenedMember({
  title,
  children,
}: {
  title: string;
  children: (member: StaffMember, reload: () => void) => ReactNode;
}) {
  const { staffMemberId = '' } = useParams();
  const query = useStaffMember(staffMemberId);

  // Start from the current server state, not from a cached one with an old version. Once the form is
  // open, later refetches must not replace it: the typed text is in it, and a stale edit must not
  // turn into a valid one.
  const [opened, setOpened] = useState<{ member: StaffMember; revision: number }>();
  if (
    opened?.member.id !== staffMemberId &&
    query.isSuccess &&
    query.isFetchedAfterMount &&
    !query.isFetching
  ) {
    setOpened({ member: query.data, revision: 0 });
  }

  if (opened?.member.id !== staffMemberId) {
    return query.error && !query.isFetching ? (
      <Stack align="center">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        <Button component={Link} to={ADMIN_STAFF_PATH} variant="default">
          Back to staff
        </Button>
      </Stack>
    ) : (
      <LoadingState />
    );
  }

  const reload = async () => {
    const result = await query.refetch();
    if (result.isSuccess) {
      // a new revision replaces the form and what is typed in it
      setOpened({ member: result.data, revision: opened.revision + 1 });
    } else {
      notifications.show({
        color: 'red',
        message: 'The staff member could not be loaded. Please try again.',
      });
    }
  };

  const { member } = opened;
  return (
    <Stack>
      <Title order={2}>{title}</Title>
      <Text>
        {member.firstName} {member.lastName} ({member.username})
      </Text>
      <div key={`${member.id}-${opened.revision}`}>{children(member, () => void reload())}</div>
    </Stack>
  );
}

interface Failure {
  messages: string[];
  unconfirmed: boolean;
}

/** What both forms do around a save: one request at a time, and no way back after leaving. */
function useSave(member: StaffMember) {
  const navigate = useNavigate();
  const [failure, setFailure] = useState<Failure>();
  const [saving, setSaving] = useState(false);
  const inFlight = useRef(false);
  const left = useRef(false);
  useEffect(() => {
    left.current = false;
    return () => {
      left.current = true;
    };
  }, []);

  /** Resolves with the field errors of the answer. */
  const save = async (
    request: () => Promise<StaffMember>,
    knownFields: string[],
  ): Promise<Record<string, string>> => {
    if (inFlight.current) return {};
    inFlight.current = true;
    setSaving(true);
    setFailure(undefined);
    try {
      const saved = await request();
      notifications.show({ message: `${saved.username} was saved.` });
      if (!left.current) void navigate(`${ADMIN_STAFF_PATH}/${member.id}`, { replace: true });
      return {};
    } catch (error) {
      const code = codeOf(error);
      const unconfirmed = isUnconfirmed(error);
      if (left.current) {
        notifications.show({
          color: 'red',
          autoClose: false,
          message: `${member.username}: ${unconfirmed ? 'we could not confirm the change' : 'the change was not saved'}. ${errorMessage(error)}`,
        });
        return {};
      }
      const { fieldErrors, unmapped } = mapProblemErrors(error, knownFields);
      if (code === 'USERNAME_TAKEN') fieldErrors.username = errorMessage(error);
      if (code === 'EMAIL_TAKEN') fieldErrors.email = errorMessage(error);
      const taken = code === 'USERNAME_TAKEN' || code === 'EMAIL_TAKEN';
      const messages =
        code === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : taken ? [] : unmapped;
      if (messages.length > 0) setFailure({ messages, unconfirmed });
      return fieldErrors;
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  return { save, saving, failure };
}

function SaveFrame({
  member,
  saving,
  failure,
  onReload,
  children,
}: {
  member: StaffMember;
  saving: boolean;
  failure: Failure | undefined;
  onReload: () => void;
  children: ReactNode;
}) {
  return (
    <Stack maw={720}>
      {failure && (
        <Alert
          color="red"
          role="alert"
          title={
            failure.unconfirmed
              ? 'We could not confirm that the change was saved'
              : 'The change was not saved'
          }
        >
          <Stack gap="xs" align="flex-start">
            {failure.messages.map((message) => (
              <span key={message}>{message}</span>
            ))}
            <Button variant="default" onClick={onReload}>
              Reload the data
            </Button>
          </Stack>
        </Alert>
      )}
      {/* what is typed during a save would be lost */}
      <Fieldset variant="unstyled" disabled={saving} miw={0}>
        <Stack>{children}</Stack>
      </Fieldset>
      <Group>
        <Button type="submit" loading={saving}>
          Save
        </Button>
        <Button component={Link} to={`${ADMIN_STAFF_PATH}/${member.id}`} variant="default">
          Cancel
        </Button>
      </Group>
    </Stack>
  );
}

function DataForm({ member, onReload }: { member: StaffMember; onReload: () => void }) {
  const update = useUpdateStaffMember(member.id);
  const { save, saving, failure } = useSave(member);
  const form = useForm({
    initialValues: {
      firstName: member.firstName,
      lastName: member.lastName,
      username: member.username,
      email: member.email,
      role: member.role as StaffRole | null,
    },
    validate: STAFF_FIELD_RULES,
  });

  return (
    <form
      noValidate
      onSubmit={form.onSubmit(async (values) => {
        const { role } = values;
        if (!role) return;
        form.setErrors(
          await save(
            () =>
              update.mutateAsync({
                firstName: values.firstName.trim(),
                lastName: values.lastName.trim(),
                username: values.username.trim().toLowerCase(),
                email: values.email.trim().toLowerCase(),
                role,
                version: member.version,
              }),
            FIELDS,
          ),
        );
      })}
    >
      <SaveFrame member={member} saving={saving} failure={failure} onReload={onReload}>
        <StaffFields
          inputProps={form.getInputProps}
          saving={saving}
          usernameLocked={
            member.status === 'PROVISIONING'
              ? undefined
              : 'Can only be changed while the status is Provisioning.'
          }
        />
        <Text size="sm" c="dimmed">
          A new role applies to the assignment of tasks at once. The rest of the application follows
          within 5 minutes.
        </Text>
      </SaveFrame>
    </form>
  );
}

function WarehousesForm({ member, onReload }: { member: StaffMember; onReload: () => void }) {
  const client = useQueryClient();
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const replace = useReplaceStaffWarehouses(member.id);
  const { save, saving, failure } = useSave(member);
  const form = useForm({
    initialValues: { warehouseIds: member.warehouseIds },
    validate: {
      warehouseIds: (v) => (v.length > 0 ? null : 'Select at least one warehouse'),
    },
  });

  if (!warehouses.data) {
    return warehouses.error ? (
      <ErrorState
        message={errorMessage(warehouses.error)}
        onRetry={() => void warehouses.refetch()}
      />
    ) : (
      <LoadingState />
    );
  }
  // a membership of a deactivated warehouse may be kept, but not added
  const selected = form.getValues().warehouseIds;
  const options = warehouses.data
    .filter((w) => w.active || member.warehouseIds.includes(w.id) || selected.includes(w.id))
    .map((w) => ({
      value: w.id,
      label: `${w.code} - ${w.name}${w.active ? '' : ' (deactivated)'}`,
    }));

  return (
    <form
      noValidate
      onSubmit={form.onSubmit(async ({ warehouseIds }) => {
        form.setErrors(
          await save(async () => {
            try {
              return await replace.mutateAsync({ warehouseIds, version: member.version });
            } catch (error) {
              // the list of warehouses on the screen is outdated
              const code = codeOf(error);
              if (code === 'WAREHOUSE_INACTIVE' || code === 'RESOURCE_NOT_FOUND') {
                void client.invalidateQueries({ queryKey: ['warehouses'] });
              }
              throw error;
            }
          }, ['warehouseIds']),
        );
      })}
    >
      <SaveFrame member={member} saving={saving} failure={failure} onReload={onReload}>
        <MultiSelect
          label="Warehouses"
          description="Only active warehouses can be added."
          withAsterisk
          searchable
          data={options}
          nothingFoundMessage="No other active warehouse matches"
          {...form.getInputProps('warehouseIds')}
          disabled={saving}
        />
        <Text size="sm" c="dimmed">
          Tasks not yet started in a removed warehouse are given to someone else; started tasks stay
          with this person. The rest of the application follows within 5 minutes.
        </Text>
      </SaveFrame>
    </form>
  );
}
