import {
  Alert,
  Button,
  Group,
  Select,
  SimpleGrid,
  Stack,
  Text,
  Title,
  UnstyledButton,
} from '@mantine/core';
import { useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { useCurrentUser } from '../auth/useCurrentUser';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { SearchInput } from '../components/SearchInput';
import { DateRangeFilter } from '../lists/DateRangeFilter';
import { dateFilter, singleFilter, useListState } from '../lists/useListState';
import { useWarehouses } from '../warehouses/api';
import { useActors } from './actors';
import { useAuditEntries, type AuditEntry } from './api';
import classes from './audit.module.css';
import { AuditEntryDrawer, type EntryFilter } from './AuditEntryDrawer';
import { formatTimestamp, humanize, KNOWN_ACTIONS, KNOWN_RESOURCE_TYPES, shortId } from './labels';
import { ResourceLink } from './ResourceLink';

const LIST_OPTIONS = {
  defaultSort: { field: 'occurredAt', direction: 'desc' },
  allowedSortFields: ['occurredAt'],
  filters: {
    action: singleFilter(),
    resourceType: singleFilter(),
    resourceId: singleFilter(),
    actorId: singleFilter(),
    sellerId: singleFilter(),
    warehouseId: singleFilter(),
    from: dateFilter('start'),
    to: dateFilter('end-exclusive'),
  },
} as const;

/** Shows the open entry; part of the address so that back closes it and a link leads to it. */
const ENTRY_PARAM = 'entry';

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
// Filters stay in the address: nothing that could be a name or an e-mail address goes there.
const CODE = /^[A-Z][A-Z0-9_]*$/;
const RESOURCE_ID = /^[A-Za-z0-9_-]{1,64}$/;
const ACTOR_ID = /^([0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}|system:[a-z-]+)$/i;

const WAREHOUSE_SORT = ['code,asc'];
// an "all" entry instead of a clear button, which would be too small to touch
const ALL = '';

const matching = (pattern: RegExp, value: string | undefined) =>
  value !== undefined && pattern.test(value) ? value : undefined;

const options = (all: string, codes: (string | undefined)[]) => [
  { value: ALL, label: all },
  ...[...new Set(codes.filter((code): code is string => Boolean(code)))]
    .sort()
    .map((code) => ({ value: code, label: humanize(code) })),
];

/** UC-ACTIVITY-003: managers see their warehouses and entries without one, admins everything. */
export function AuditLogPage() {
  const list = useListState(LIST_OPTIONS);
  const [params, setParams] = useSearchParams();
  const user = useCurrentUser();
  const navigate = useNavigate();
  // set when the drawer was opened from this list, which back then returns to
  const fromList = (useLocation().state as { fromList?: boolean } | null)?.fromList === true;
  const { filters, query } = list;
  // a hand-edited value in the address would only be answered with an error
  const action = matching(CODE, filters.action);
  const resourceType = matching(CODE, filters.resourceType);
  const resourceId = matching(RESOURCE_ID, filters.resourceId);
  const actorId = matching(ACTOR_ID, filters.actorId);
  const sellerId = matching(UUID, filters.sellerId);
  const warehouseId = matching(UUID, filters.warehouseId);
  const entryId = matching(UUID, params.get(ENTRY_PARAM) ?? undefined);

  const entries = useAuditEntries({
    page: query.page,
    size: query.size,
    sort: query.sort,
    action,
    resourceType,
    resourceId,
    actorId,
    sellerId,
    warehouseId,
    occurredFrom: query.from,
    occurredTo: query.to,
  });
  const warehouses = useWarehouses(WAREHOUSE_SORT);
  const actorOf = useActors(entries.data?.content ?? []);
  const codes = new Map(warehouses.data?.map((w) => [w.id, w.code]));
  const warehouseCode = (id: string) => codes.get(id) ?? shortId(id);
  // the service answers another warehouse with an empty page: offer only the own ones
  const ownWarehouses = (warehouses.data ?? []).filter(
    (w) => user?.roles.includes('ADMIN') || user?.warehouseIds.includes(w.id),
  );
  const filtered = Boolean(
    action ||
    resourceType ||
    resourceId ||
    actorId ||
    sellerId ||
    warehouseId ||
    filters.from ||
    filters.to,
  );

  const withoutEntry = () => {
    const next = new URLSearchParams(params);
    next.delete(ENTRY_PARAM);
    return next;
  };
  const openEntry = (id: string) => {
    const next = withoutEntry();
    next.set(ENTRY_PARAM, id);
    setParams(next, { state: { fromList: true } });
  };
  const closeEntry = () => {
    // not a second copy of the list in the history; a link straight to an entry has nothing behind
    if (fromList) void navigate(-1);
    else setParams(withoutEntry(), { replace: true });
  };

  // one navigation: the other filters go and the drawer closes
  const showOnly = (filter: EntryFilter) =>
    setParams((previous) => {
      const next = new URLSearchParams();
      const size = previous.get('size');
      if (size) next.set('size', size);
      for (const [key, value] of Object.entries(filter)) {
        if (value) next.set(key, value);
      }
      return next;
    });

  const columns: DataTableColumn<AuditEntry>[] = [
    {
      accessor: 'occurredAt',
      title: 'Time',
      sortable: true,
      noWrap: true,
      render: (e) => (
        <UnstyledButton
          className={classes.target}
          aria-label={`Show ${humanize(e.action)} of ${formatTimestamp(e.occurredAt)}`}
          c="var(--mantine-color-anchor)"
          onClick={(event) => {
            event.stopPropagation();
            openEntry(e.id);
          }}
        >
          {formatTimestamp(e.occurredAt)}
        </UnstyledButton>
      ),
    },
    { accessor: 'action', title: 'Action', render: (e) => humanize(e.action) },
    {
      accessor: 'actorId',
      title: 'Actor',
      render: (e) => {
        const actor = actorOf(e);
        return (
          <div>
            <Text size="sm">{actor.name}</Text>
            <Text size="xs" c="dimmed">
              {actor.roles}
            </Text>
          </div>
        );
      },
    },
    {
      accessor: 'resourceId',
      title: 'Resource',
      render: (e) => (
        <Group gap="xs" wrap="nowrap">
          <Text size="sm">{humanize(e.resourceType)}</Text>
          <ResourceLink type={e.resourceType} id={e.resourceId} label={shortId(e.resourceId)} />
        </Group>
      ),
    },
    {
      accessor: 'warehouseId',
      title: 'Warehouse',
      render: (e) => (e.warehouseId ? warehouseCode(e.warehouseId) : '-'),
    },
  ];

  return (
    <Stack>
      <Title order={2}>Audit log</Title>
      <Text c="dimmed" size="sm">
        Times and dates are in your time zone ({Intl.DateTimeFormat().resolvedOptions().timeZone}).
      </Text>
      {warehouses.error && (
        <Alert color="red" role="alert" title="The warehouses could not be loaded">
          <Stack gap="xs" align="flex-start">
            {errorMessage(warehouses.error)}
            <Button variant="default" onClick={() => void warehouses.refetch()}>
              Load warehouses again
            </Button>
          </Stack>
        </Alert>
      )}
      <DateRangeFilter
        value={{ from: filters.from, to: filters.to }}
        onChange={(range) => list.setFilters({ from: range.from, to: range.to })}
      />
      <SimpleGrid cols={{ base: 1, sm: 2, lg: 3 }}>
        <Select
          label="Action"
          searchable
          allowDeselect={false}
          // what is on the page or in the address is offered too: it may be newer than this list
          data={options('All actions', [
            ...KNOWN_ACTIONS,
            ...(entries.data?.content.map((e) => e.action) ?? []),
            action,
          ])}
          value={action ?? ALL}
          onChange={(value) => list.setFilters({ action: value || undefined })}
          onFocus={(e) => e.currentTarget.select()}
        />
        <Select
          label="Warehouse"
          allowDeselect={false}
          data={[
            { value: ALL, label: 'All warehouses' },
            ...ownWarehouses.map((w) => ({ value: w.id, label: `${w.code} - ${w.name}` })),
          ]}
          value={warehouseId ?? ALL}
          onChange={(value) => list.setFilters({ warehouseId: value || undefined })}
        />
        <Select
          label="Resource type"
          allowDeselect={false}
          data={options('All types', [
            ...KNOWN_RESOURCE_TYPES,
            ...(entries.data?.content.map((e) => e.resourceType) ?? []),
            resourceType,
          ])}
          value={resourceType ?? ALL}
          onChange={(value) => list.setFilters({ resourceType: value || undefined })}
        />
        <SearchInput
          label="Resource ID"
          value={resourceId}
          onChange={(value) => list.setFilters({ resourceId: value })}
          validate={(value) => (RESOURCE_ID.test(value) ? undefined : 'Enter a complete ID')}
        />
        <SearchInput
          label="Actor ID"
          placeholder="User ID or system:name"
          value={actorId}
          onChange={(value) => list.setFilters({ actorId: value })}
          validate={(value) =>
            ACTOR_ID.test(value) ? undefined : 'Enter a user ID or system:service-name'
          }
        />
        <SearchInput
          label="Seller ID"
          value={sellerId}
          onChange={(value) => list.setFilters({ sellerId: value })}
          validate={(value) => (UUID.test(value) ? undefined : 'Enter a complete seller ID')}
        />
      </SimpleGrid>
      {filtered && (
        <Group>
          <Button variant="default" onClick={list.resetFilters}>
            Clear filters
          </Button>
        </Group>
      )}
      <DataTable
        label="Audit log"
        columns={columns}
        data={entries.data}
        isLoading={entries.isLoading}
        isFetching={entries.isFetching}
        error={entries.error}
        onRetry={() => void entries.refetch()}
        onRowClick={(e) => openEntry(e.id)}
        emptyTitle={filtered ? 'No entries match the filters' : 'No entries'}
        {...list.tableProps}
      />
      <AuditEntryDrawer
        entryId={entryId}
        warehouseCode={warehouseCode}
        onClose={closeEntry}
        onFilter={showOnly}
      />
    </Stack>
  );
}
