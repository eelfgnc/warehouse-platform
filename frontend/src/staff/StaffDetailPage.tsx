import { Alert, Button, Group, Stack, Table, Title } from '@mantine/core';
import { Link, useParams } from 'react-router-dom';
import { errorMessage, messageForCode } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { formatDateTime } from '../products/labels';
import { useWarehouses } from '../warehouses/api';
import { useStaffMember } from './api';
import { ROLE_LABELS } from './labels';
import { StaffStatusBadge, SyncStatusBadge } from './StaffBadges';
import type { StaffMember } from './types';

const WAREHOUSE_SORT = ['code,asc'];

/** UC-WAREHOUSE-011 */
export function StaffDetailPage({ basePath }: { basePath: string }) {
  const { staffMemberId = '' } = useParams();
  const query = useStaffMember(staffMemberId);
  const back = (
    <Button component={Link} to={basePath} variant="default">
      Back to staff
    </Button>
  );

  if (!query.data) {
    return query.error ? (
      <Stack align="center">
        <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        {back}
      </Stack>
    ) : (
      <LoadingState />
    );
  }
  return <StaffCard member={query.data} back={back} />;
}

function StaffCard({ member, back }: { member: StaffMember; back: React.ReactNode }) {
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const names = new Map(warehouses.data?.map((w) => [w.id, `${w.code} - ${w.name}`]));
  const time = (iso: string | undefined) => (iso ? formatDateTime(iso) : undefined);

  const rows: [string, React.ReactNode][] = [
    ['Username', member.username],
    ['E-mail', member.email],
    ['Role', ROLE_LABELS[member.role]],
    [
      'Warehouses',
      warehouses.error
        ? 'The warehouse names could not be loaded. Reload the page to try again.'
        : member.warehouseIds.map((id) => names.get(id) ?? '—').join(', '),
    ],
    ['Sync status', <SyncStatusBadge key="sync" status={member.keycloakSyncStatus} />],
    ['Last synced', time(member.lastSyncedAt) ?? 'Never'],
    ['Created', formatDateTime(member.createdAt)],
    ['Activated', time(member.activatedAt)],
    ['Deactivated', time(member.deactivatedAt)],
    ['Last changed', formatDateTime(member.updatedAt)],
    // the service sends the error details to admins only (BR-1a)
    ['Sync error', messageForCode(member.lastErrorCode) ?? member.lastErrorMessage],
    ['Sync error code', member.lastErrorCode],
    ['Attempts', member.attempts || undefined],
  ];

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>
            {member.firstName} {member.lastName}
          </Title>
          <StaffStatusBadge status={member.status} />
        </Group>
        {back}
      </Group>
      {member.status === 'PROVISIONING' && (
        <Alert color="yellow" role="alert" title="The sign-in account is not finished">
          This person cannot sign in yet. Do not create the account a second time. It has to be
          finished with &quot;retry provisioning&quot;, which is not available in this application
          yet.
        </Alert>
      )}
      <Table variant="vertical" withTableBorder>
        <Table.Tbody>
          {rows
            .filter(([, value]) => value !== undefined && value !== null && value !== '')
            .map(([label, value]) => (
              <Table.Tr key={label}>
                <Table.Th w={220}>{label}</Table.Th>
                <Table.Td>{value}</Table.Td>
              </Table.Tr>
            ))}
        </Table.Tbody>
      </Table>
    </Stack>
  );
}
