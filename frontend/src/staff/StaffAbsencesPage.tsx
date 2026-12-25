import { Alert, Button, Group, Stack, Text, Title } from '@mantine/core';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import type { Absence } from './absenceApi';
import { AbsenceList } from './AbsenceList';
import { useStaffMember } from './api';
import { RecordAbsenceDialog } from './RecordAbsenceDialog';
import { RemoveAbsenceDialog } from './RemoveAbsenceDialog';
import type { StaffMember } from './types';

/** Absences of one staff member for managers and admins (UC-WAREHOUSE-018 to 020). */
export function StaffAbsencesPage({ basePath }: { basePath: string }) {
  const { staffMemberId = '' } = useParams();
  const member = useStaffMember(staffMemberId);

  if (!member.data) {
    return member.error ? (
      <Stack align="center">
        <ErrorState message={errorMessage(member.error)} onRetry={() => void member.refetch()} />
        <Button component={Link} to={basePath} variant="default">
          Back to staff
        </Button>
      </Stack>
    ) : (
      <LoadingState />
    );
  }
  // keyed: an open dialog never moves on to another member
  return <Absences key={member.data.id} member={member.data} basePath={basePath} />;
}

function Absences({ member, basePath }: { member: StaffMember; basePath: string }) {
  const [recording, setRecording] = useState(false);
  const [removing, setRemoving] = useState<Absence>();
  const name = `${member.firstName} ${member.lastName}`;
  const recordButton = <Button onClick={() => setRecording(true)}>Record absence</Button>;

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Absences of {name}</Title>
        <Group>
          <Button component={Link} to={`${basePath}/${member.id}`} variant="default">
            Back to staff member
          </Button>
          {recordButton}
        </Group>
      </Group>
      <Text>
        Whole days, first and last included, by the local date of each warehouse. An absence applies
        in every warehouse of this person.
      </Text>
      {member.status !== 'ACTIVE' && (
        <Alert color="yellow">
          This account is not active, so it is given no tasks. Absences can still be recorded.
        </Alert>
      )}
      <AbsenceList staffMemberId={member.id} onRemove={setRemoving} emptyAction={recordButton} />
      {recording && (
        <RecordAbsenceDialog
          staffMemberId={member.id}
          name={name}
          active={member.status === 'ACTIVE'}
          onClose={() => setRecording(false)}
        />
      )}
      {removing && (
        <RemoveAbsenceDialog
          staffMemberId={member.id}
          name={name}
          absence={removing}
          onClose={() => setRemoving(undefined)}
        />
      )}
    </Stack>
  );
}
