import { Alert, Button, Group, Stack, Table, Title } from '@mantine/core';
import { Link, useParams } from 'react-router-dom';
import { formatAddress } from '../address/address';
import { errorMessage } from '../api/problemMessages';
import { useCurrentUser } from '../auth/useCurrentUser';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { formatDateTime } from '../products/labels';
import { useSeller } from './api';
import { ProvisioningBadge } from './ProvisioningBadge';
import { RetryProvisioning } from './RetryProvisioning';
import type { ProvisioningStatus, Seller } from './types';

const PROVISIONING: Record<ProvisioningStatus, { color: string; text: string }> = {
  PENDING: { color: 'blue', text: 'The seller account is being set up.' },
  SYNCED: { color: 'green', text: 'The seller account is ready to use.' },
  FAILED: { color: 'red', text: 'The seller account could not be set up.' },
};

interface SellerDetailPageProps {
  basePath: string;
  /** Offers editing and the retry of the provisioning (admin area). */
  canManage?: boolean;
}

/** UC-SELLER-007, with the retry of UC-SELLER-006 for admins. */
export function SellerDetailPage({ basePath, canManage = false }: SellerDetailPageProps) {
  const { sellerId = '' } = useParams();
  const query = useSeller(sellerId);
  // the server leaves the sync details out for everyone else; they are not shown either
  const isAdmin = useCurrentUser()?.roles.includes('ADMIN') ?? false;
  const seller = query.data;

  if (!seller) {
    return query.error ? (
      <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
    ) : (
      <LoadingState />
    );
  }

  const provisioning = PROVISIONING[seller.provisioningStatus];
  const profile: [string, string][] = [
    ['Contact person', seller.contactName],
    ['Phone', seller.phone],
    ['Tax number', seller.taxNumber ?? '-'],
    ['Address', formatAddress(seller.address)],
    ['Seller ID', seller.id],
    ['Application ID', seller.applicationId],
    ...(seller.provisioningSyncedAt
      ? [['Account set up', formatDateTime(seller.provisioningSyncedAt)] as [string, string]]
      : []),
    ['Created', formatDateTime(seller.createdAt)],
    ['Last changed', formatDateTime(seller.updatedAt)],
  ];

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>{seller.companyName}</Title>
          <ProvisioningBadge status={seller.provisioningStatus} />
        </Group>
        <Group>
          <Button component={Link} to={basePath} variant="default">
            Back to sellers
          </Button>
          {canManage && (
            <>
              <Button component={Link} to={`${basePath}/${seller.id}/edit`}>
                Edit
              </Button>
              <RetryProvisioning seller={seller} />
            </>
          )}
        </Group>
      </Group>
      {provisioning && <Alert color={provisioning.color}>{provisioning.text}</Alert>}
      <Details rows={profile} />
      {isAdmin && <SyncDetails seller={seller} />}
    </Stack>
  );
}

function SyncDetails({ seller }: { seller: Seller }) {
  if (seller.attemptCount === undefined) return null;
  return (
    <Stack gap="xs">
      <Title order={3}>Latest account sync</Title>
      <Details
        rows={[
          ['Failed attempts', String(seller.attemptCount)],
          ['Last attempt', seller.lastAttemptAt ? formatDateTime(seller.lastAttemptAt) : '-'],
          ['Last error', seller.lastError ?? '-'],
        ]}
      />
    </Stack>
  );
}

function Details({ rows }: { rows: [string, string][] }) {
  return (
    <Table variant="vertical" layout="fixed" withTableBorder>
      <Table.Tbody>
        {rows.map(([label, value]) => (
          <Table.Tr key={label}>
            <Table.Th w={220}>{label}</Table.Th>
            <Table.Td style={{ overflowWrap: 'anywhere', whiteSpace: 'pre-line' }}>
              {value}
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}
