import { Button, Stack, Text } from '@mantine/core';
import { useEffect, type ReactNode } from 'react';
import { DataTable, type DataTableColumn } from '../components/DataTable';
import { formatDate } from '../inbound/labels';
import { DateRangeFilter } from '../lists/DateRangeFilter';
import { dateFilter, useListState } from '../lists/useListState';
import { formatDateTime } from '../products/labels';
import { useAbsences, type Absence } from './absenceApi';
import { isSurelyPast } from './absenceDates';
import classes from './staff.module.css';

const LIST_OPTIONS = {
  defaultSort: { field: 'fromDate', direction: 'asc' },
  allowedSortFields: ['fromDate', 'createdAt'],
  filters: { from: dateFilter(), to: dateFilter() },
} as const;

interface AbsenceListProps {
  staffMemberId: string;
  /** Absent for those who only read (workers). */
  onRemove?: (absence: Absence) => void;
  emptyAction?: ReactNode;
}

/** UC-WAREHOUSE-019 */
export function AbsenceList({ staffMemberId, onRemove, emptyAction }: AbsenceListProps) {
  const list = useListState(LIST_OPTIONS);
  const { from, to } = list.filters;
  const absences = useAbsences(staffMemberId, list.query);
  const filtered = Boolean(from || to);

  // the last row of the last page was removed: go to the page that is now last
  const { page, size, sort } = list;
  const { onStateChange } = list.tableProps;
  const data = absences.data;
  const beyond =
    !absences.isPlaceholderData && data !== undefined && page > 0 && data.content.length === 0;
  const lastPage = Math.max((data?.page.totalPages ?? 1) - 1, 0);
  useEffect(() => {
    if (beyond) onStateChange({ page: lastPage, size, sort });
  }, [beyond, lastPage, size, sort, onStateChange]);

  const columns: DataTableColumn<Absence>[] = [
    {
      // one column for the period: the action stays in sight on a tablet
      accessor: 'fromDate',
      title: 'Days',
      sortable: true,
      render: (a) => (
        <>
          <span className={classes.day}>{formatDate(a.fromDate)}</span> to{' '}
          <span className={classes.day}>{formatDate(a.toDate)}</span>
        </>
      ),
    },
    {
      accessor: 'note',
      title: 'Note',
      render: (a) => <Text className={classes.note}>{a.note}</Text>,
    },
    {
      accessor: 'createdAt',
      title: 'Recorded',
      sortable: true,
      render: (a) => formatDateTime(a.createdAt),
    },
  ];
  if (onRemove) {
    columns.push({
      accessor: 'id',
      title: 'Action',
      render: (a) =>
        isSurelyPast(a.toDate) ? (
          <Text c="dimmed">Past</Text>
        ) : (
          <Button
            variant="outline"
            color="red"
            aria-label={`Remove absence from ${formatDate(a.fromDate)} to ${formatDate(a.toDate)}`}
            onClick={() => onRemove(a)}
          >
            Remove
          </Button>
        ),
    });
  }

  return (
    <Stack>
      <DateRangeFilter
        fromLabel="Show from"
        toLabel="Show until"
        value={{ from, to }}
        onChange={list.setFilters}
      />
      <DataTable
        label="Absences"
        columns={columns}
        data={data}
        isLoading={absences.isLoading}
        isFetching={absences.isFetching}
        error={absences.error}
        onRetry={() => void absences.refetch()}
        emptyTitle={filtered ? 'No absences in this period' : 'No absences recorded'}
        emptyAction={
          filtered ? (
            <Button variant="default" onClick={list.resetFilters}>
              Show all absences
            </Button>
          ) : (
            emptyAction
          )
        }
        {...list.tableProps}
      />
    </Stack>
  );
}
