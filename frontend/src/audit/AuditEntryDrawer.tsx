import { Button, Drawer, Group, Stack, Text, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { errorCorrelationId, errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { SellerName } from '../inbound/SellerName';
import { useActors } from './actors';
import { useAuditEntry, type AuditEntry } from './api';
import classes from './audit.module.css';
import { AuditDetails } from './AuditDetails';
import { formatTimestamp, humanize } from './labels';
import { ResourceLink } from './ResourceLink';

export interface EntryFilter {
  resourceType?: string;
  resourceId?: string;
  actorId?: string;
}

interface AuditEntryDrawerProps {
  /** The entry to show; undefined keeps the drawer closed. */
  entryId: string | undefined;
  warehouseCode: (warehouseId: string) => string;
  onClose: () => void;
  /** Replaces the filters of the list with these. */
  onFilter: (filter: EntryFilter) => void;
}

/** UC-ACTIVITY-003 step 4: one entry with its details. */
export function AuditEntryDrawer({ entryId, ...props }: AuditEntryDrawerProps) {
  const entry = useAuditEntry(entryId);
  const failed = entry.error && !entry.data;
  const reference = errorCorrelationId(entry.error);
  return (
    <Drawer
      opened={entryId !== undefined}
      onClose={props.onClose}
      position="right"
      size="lg"
      title="Audit entry"
      // the theme does not enlarge the close button of a drawer: 44 px (ADR-0016)
      closeButtonProps={{ 'aria-label': 'Close', size: 'xl' }}
    >
      {failed ? (
        <ErrorState
          message={`${errorMessage(entry.error)}${reference ? ` (Reference: ${reference})` : ''}`}
          onRetry={() => void entry.refetch()}
        />
      ) : entry.data ? (
        <Entry entry={entry.data} {...props} />
      ) : (
        <LoadingState />
      )}
    </Drawer>
  );
}

type EntryProps = Omit<AuditEntryDrawerProps, 'entryId' | 'onClose'> & { entry: AuditEntry };

function Entry({ entry, warehouseCode, onFilter }: EntryProps) {
  const actor = useActors([entry])(entry);
  return (
    <Stack>
      <Title order={3}>{humanize(entry.action)}</Title>
      <Stack component="dl" gap="xs" m={0}>
        <Field label="Time">{formatTimestamp(entry.occurredAt)}</Field>
        <Field label="Actor">
          {actor.name} ({actor.roles})
        </Field>
        <Field label="Actor ID">{entry.actorId}</Field>
        <Field label="Resource type">{humanize(entry.resourceType)}</Field>
        <Field label="Resource ID">
          <ResourceLink type={entry.resourceType} id={entry.resourceId} label={entry.resourceId} />
        </Field>
        <Field label="Warehouse">
          {entry.warehouseId ? warehouseCode(entry.warehouseId) : 'None'}
        </Field>
        <Field label="Seller">
          {entry.sellerId ? (
            <ResourceLink
              type="SELLER"
              id={entry.sellerId}
              label={<SellerName sellerId={entry.sellerId} />}
            />
          ) : (
            'None'
          )}
        </Field>
        <Field label="Recorded">{formatTimestamp(entry.recordedAt)}</Field>
        <Field label="Source">{entry.source}</Field>
        <Field label="Trace ID">{entry.traceId ?? 'None'}</Field>
        <Field label="Action code">{entry.action}</Field>
        <Field label="Entry ID">{entry.id}</Field>
      </Stack>
      <Title order={4}>Details</Title>
      <AuditDetails details={entry.details} />
      <Group>
        <Button
          variant="default"
          onClick={() =>
            onFilter({ resourceType: entry.resourceType, resourceId: entry.resourceId })
          }
        >
          History of this resource
        </Button>
        <Button variant="default" onClick={() => onFilter({ actorId: entry.actorId })}>
          Entries of this actor
        </Button>
      </Group>
    </Stack>
  );
}

function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <Text component="dt" size="sm" c="dimmed">
        {label}
      </Text>
      <dd className={`${classes.field} ${classes.value}`}>{children}</dd>
    </div>
  );
}
