import { Alert, Anchor, Button, Select, Stack, Text } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { useCanMaintainLocations } from '../locations/access';
import { useQuarantineLocations } from '../locations/api';
import { LOCATIONS_PATH } from '../locations/paths';
import classes from './staff.module.css';

interface Props {
  warehouseId: string;
  value: string | null;
  onChange: (value: string | null) => void;
  error?: ReactNode;
  /** What cannot be done without such a location. */
  without?: string;
}

/** An active quarantine location: for what an inspection rejects, or for damaged stock. */
export function QuarantineLocationSelect({
  warehouseId,
  value,
  onChange,
  error,
  without = 'rejected goods cannot be recorded',
}: Props) {
  const locations = useQuarantineLocations(warehouseId);
  const canMaintain = useCanMaintainLocations();
  const found = locations.data;

  const reload = (
    <Button variant="default" onClick={() => void locations.refetch()}>
      Load locations again
    </Button>
  );

  if (locations.error && !found) {
    return (
      <Alert color="red" role="alert" title="The quarantine locations could not be loaded">
        <Stack gap="xs" align="flex-start">
          {errorMessage(locations.error)}
          {reload}
        </Stack>
      </Alert>
    );
  }
  if (found?.length === 0) {
    return (
      <Alert color="orange" role="alert" title="No quarantine location">
        <Stack gap="xs" align="flex-start">
          <Text>This warehouse has no active quarantine location, so {without}.</Text>
          {canMaintain ? (
            <Anchor
              component={Link}
              to={`${LOCATIONS_PATH}/new?warehouseId=${warehouseId}`}
              className={classes.rowLink}
            >
              Create a location
            </Anchor>
          ) : (
            <Text>Ask a warehouse manager to create one.</Text>
          )}
          {reload}
        </Stack>
      </Alert>
    );
  }
  return (
    <Select
      label="Quarantine location"
      placeholder={found ? 'Select a location' : 'Loading locations…'}
      disabled={!found}
      withAsterisk
      searchable
      nothingFoundMessage="No location matches"
      maw={360}
      data={(found ?? []).map((location) => ({ value: location.id, label: location.code }))}
      value={value}
      onChange={onChange}
      error={error}
    />
  );
}
