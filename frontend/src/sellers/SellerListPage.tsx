import { Anchor, Button, Group, MultiSelect, Stack, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { multiFilter, singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { useSellers } from './api';
import { PROVISIONING_LABELS, PROVISIONING_STATUSES } from './labels';
import { ProvisioningBadge } from './ProvisioningBadge';
import type { ProvisioningStatus, SellerSummary } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'companyName', direction: 'asc' },
  allowedSortFields: ['companyName', 'createdAt'],
  filters: {
    q: singleFilter(),
    provisioningStatus: multiFilter(PROVISIONING_STATUSES),
  },
} as const;

/** UC-SELLER-007. `basePath` is where the list lives, so its links stay in that area. */
export function SellerListPage({ basePath }: { basePath: string }) {
  const navigate = useNavigate();
  const list = useListState(LIST_OPTIONS);
  const { q, provisioningStatus } = list.filters;
  const sellers = useSellers(list.query);
  const filtered = Boolean(q || provisioningStatus);

  const columns: DataTableColumn<SellerSummary>[] = [
    {
      accessor: 'companyName',
      title: 'Company',
      sortable: true,
      render: (s) => (
        <Anchor
          component={Link}
          to={`${basePath}/${s.id}`}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {s.companyName}
        </Anchor>
      ),
    },
    { accessor: 'contactName', title: 'Contact' },
    { accessor: 'country', title: 'Country' },
    {
      accessor: 'provisioningStatus',
      title: 'Provisioning',
      render: (s) => <ProvisioningBadge status={s.provisioningStatus} />,
    },
    {
      accessor: 'createdAt',
      title: 'Created',
      sortable: true,
      render: (s) => formatDateTime(s.createdAt),
    },
  ];

  return (
    <Stack>
      <Title order={2}>Sellers</Title>
      <Group align="flex-start">
        <SearchInput
          label="Search"
          placeholder="Company or contact"
          value={q}
          onChange={(value) => list.setFilters({ q: value })}
        />
        <MultiSelect
          label="Provisioning status"
          placeholder={provisioningStatus ? undefined : 'All'}
          clearable
          data={PROVISIONING_STATUSES.map((value) => ({
            value,
            label: PROVISIONING_LABELS[value],
          }))}
          value={provisioningStatus ?? []}
          onChange={(value) =>
            list.setFilters({ provisioningStatus: value as ProvisioningStatus[] })
          }
        />
      </Group>
      <DataTable
        label="Sellers"
        columns={columns}
        data={sellers.data}
        isLoading={sellers.isLoading}
        isFetching={sellers.isFetching}
        error={sellers.error}
        onRetry={() => void sellers.refetch()}
        onRowClick={(s) => void navigate(`${basePath}/${s.id}`)}
        emptyTitle={filtered ? 'No sellers match the filters' : 'No sellers yet'}
        emptyAction={
          filtered ? (
            <Button variant="default" onClick={list.resetFilters}>
              Clear filters
            </Button>
          ) : undefined
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
