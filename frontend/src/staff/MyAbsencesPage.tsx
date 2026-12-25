import { Stack, Text, Title } from '@mantine/core';
import { ApiError } from '../api/problem';
import { errorMessage } from '../api/problemMessages';
import { EmptyState } from '../components/EmptyState';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useOwnStaffProfile } from './absenceApi';
import { AbsenceList } from './AbsenceList';

/** The signed-in worker's or manager's own absences, read only (UC-WAREHOUSE-019). */
export function MyAbsencesPage() {
  const profile = useOwnStaffProfile();

  let content;
  if (profile.data) {
    content = <AbsenceList staffMemberId={profile.data.id} />;
  } else if (profile.error instanceof ApiError && profile.error.httpStatus === 404) {
    content = (
      <EmptyState
        title="You have no staff profile"
        description="Absences are recorded for warehouse workers and managers."
      />
    );
  } else if (profile.error) {
    content = (
      <ErrorState message={errorMessage(profile.error)} onRetry={() => void profile.refetch()} />
    );
  } else {
    content = <LoadingState />;
  }

  return (
    <Stack>
      <Title order={2}>My absences</Title>
      <Text>Absences are recorded and removed by a warehouse manager.</Text>
      {content}
    </Stack>
  );
}
