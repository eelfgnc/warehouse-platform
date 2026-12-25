import { Button, Stack, Table } from '@mantine/core';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import classes from '../inbound/staff.module.css';
import { LOCATIONS_PATH } from '../locations/paths';
import { useStaffNames } from '../orders/staffNames';
import { formatDateTime } from '../products/labels';
import { STAFF_CAUSE_LABELS, STAFF_STATUS_LABELS } from './staffLabels';
import type { StaffHistoryEntry } from './staffTypes';
import { Wrap } from './Wrap';

/** A unit that was moved or reserved often has many entries; the latest ones matter most. */
const SHOWN = 20;

/** UC-INVENTORY-003: the history with location, cause and acting user, newest first. */
export function StaffUnitHistory({ entries }: { entries: StaffHistoryEntry[] }) {
  const [all, setAll] = useState(false);
  // the API returns the oldest first
  const newest = [...entries].reverse();
  const shown = all ? newest : newest.slice(0, SHOWN);
  const name = useStaffNames(shown.flatMap((e) => (e.actorUserId ? [e.actorUserId] : [])));

  return (
    <Stack align="flex-start">
      <Table.ScrollContainer minWidth={900} w="100%">
        <Table aria-label="History" withTableBorder>
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Date</Table.Th>
              <Table.Th>What happened</Table.Th>
              <Table.Th>Location after</Table.Th>
              <Table.Th>By</Table.Th>
              <Table.Th>Status before</Table.Th>
              <Table.Th>Status after</Table.Th>
              <Table.Th>Cause ID</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {shown.map((entry, index) => (
              // counted from the oldest entry, so that "show all" keeps the rows
              <Table.Tr key={entries.length - index}>
                <Table.Td>{formatDateTime(entry.occurredAt)}</Table.Td>
                <Table.Td>{STAFF_CAUSE_LABELS[entry.cause] ?? entry.cause}</Table.Td>
                <Table.Td>
                  {entry.locationId ? (
                    <Link to={`${LOCATIONS_PATH}/${entry.locationId}`} className={classes.rowLink}>
                      {entry.locationCode ?? 'Not known yet'}
                    </Link>
                  ) : (
                    '-'
                  )}
                </Table.Td>
                <Table.Td>{entry.actorUserId ? name(entry.actorUserId) : 'System'}</Table.Td>
                <Table.Td>
                  {entry.fromStatus
                    ? (STAFF_STATUS_LABELS[entry.fromStatus] ?? entry.fromStatus)
                    : '-'}
                </Table.Td>
                <Table.Td>{STAFF_STATUS_LABELS[entry.toStatus] ?? entry.toStatus}</Table.Td>
                <Table.Td>
                  <Wrap miw={140} maw={200}>
                    {entry.causeId ?? '-'}
                  </Wrap>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Table.ScrollContainer>
      {entries.length > SHOWN && (
        <Button variant="default" onClick={() => setAll(!all)}>
          {all ? `Show the latest ${SHOWN} only` : `Show all ${entries.length} entries`}
        </Button>
      )}
    </Stack>
  );
}
