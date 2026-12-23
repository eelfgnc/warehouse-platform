import { Anchor, Button, Group, Select, Stack, Title } from '@mantine/core';
import { Link, useNavigate } from 'react-router-dom';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { DateRangeFilter } from '../lists/DateRangeFilter';
import { dateFilter, singleFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { useApplications } from './api';
import { APPLICATIONS_PATH } from './paths';
import { StatusBadge } from './StatusBadge';
import type { ApplicationSummary } from './types';

const LIST_OPTIONS = {
  defaultSort: { field: 'submittedAt', direction: 'desc' },
  allowedSortFields: ['submittedAt', 'companyName'],
  filters: {
    status: singleFilter(['PENDING', 'APPROVED', 'REJECTED'] as const),
    q: singleFilter(),
    submittedFrom: dateFilter('start'),
    submittedTo: dateFilter('end-exclusive'),
  },
} as const;

/** UC-SELLER-003 */
export function ApplicationListPage() {
  const navigate = useNavigate();
  const list = useListState(LIST_OPTIONS);
  const { status, q, submittedFrom, submittedTo } = list.filters;
  const applications = useApplications({
    ...list.query,
    status: status && [status],
  });
  const filtered = Boolean(status || q || submittedFrom || submittedTo);

  const columns: DataTableColumn<ApplicationSummary>[] = [
    {
      accessor: 'companyName',
      title: 'Company',
      sortable: true,
      render: (a) => (
        <Anchor
          component={Link}
          to={`${APPLICATIONS_PATH}/${a.id}`}
          onClick={(e: React.MouseEvent) => e.stopPropagation()}
        >
          {a.companyName}
        </Anchor>
      ),
    },
    { accessor: 'contactName', title: 'Contact' },
    { accessor: 'applicantEmail', title: 'E-mail', render: (a) => a.applicantEmail ?? '-' },
    { accessor: 'country', title: 'Country' },
    { accessor: 'status', title: 'Status', render: (a) => <StatusBadge status={a.status} /> },
    {
      accessor: 'submittedAt',
      title: 'Submitted',
      sortable: true,
      render: (a) => formatDateTime(a.submittedAt),
    },
    {
      accessor: 'decidedAt',
      title: 'Decided',
      render: (a) => (a.decidedAt ? formatDateTime(a.decidedAt) : '-'),
    },
  ];

  return (
    <Stack>
      <Title order={2}>Seller applications</Title>
      <Group align="flex-start">
        <SearchInput
          label="Search"
          placeholder="Company, contact, e-mail or tax number"
          value={q}
          onChange={(value) => list.setFilters({ q: value })}
        />
        <Select
          label="Status"
          placeholder="All"
          clearable
          data={[
            { value: 'PENDING', label: 'Pending' },
            { value: 'APPROVED', label: 'Approved' },
            { value: 'REJECTED', label: 'Rejected' },
          ]}
          value={status ?? null}
          onChange={(value) => list.setFilters({ status: (value ?? undefined) as typeof status })}
        />
        <DateRangeFilter
          fromLabel="Submitted from"
          toLabel="Submitted to"
          value={{ from: submittedFrom, to: submittedTo }}
          onChange={({ from, to }) => list.setFilters({ submittedFrom: from, submittedTo: to })}
        />
      </Group>
      <DataTable
        label="Seller applications"
        columns={columns}
        data={applications.data}
        isLoading={applications.isLoading}
        isFetching={applications.isFetching}
        error={applications.error}
        onRetry={() => void applications.refetch()}
        onRowClick={(a) => void navigate(`${APPLICATIONS_PATH}/${a.id}`)}
        emptyTitle={filtered ? 'No applications match the filters' : 'No applications yet'}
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
