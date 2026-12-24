import { Button, Stack, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { errorMessage } from '../api/problemMessages';
import { EmptyState } from '../components/EmptyState';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { codeOf } from '../inbound/outcome';
import { useProfile, useUpdateProfile, type Profile } from './api';
import { ProfileForm } from './ProfileForm';

/** UC-SELLER-008: the seller's own company profile. */
export function ProfilePage() {
  const query = useProfile();
  const update = useUpdateProfile();
  // Start from the current server state, not from a cached copy with an old version. Once the form is
  // open, later refetches must not replace it: the typed input is in it.
  const [opened, setOpened] = useState<{ profile: Profile; revision: number }>();
  if (!opened && query.isSuccess && query.isFetchedAfterMount && !query.isFetching) {
    setOpened({ profile: query.data, revision: 0 });
  }

  const reload = async () => {
    const result = await query.refetch();
    if (result.isSuccess) {
      // a new revision replaces the form and what is typed in it
      setOpened((old) => ({ profile: result.data, revision: (old?.revision ?? 0) + 1 }));
    } else {
      notifications.show({
        color: 'red',
        message: 'Your profile could not be loaded. Please try again.',
      });
    }
  };

  const content = () => {
    if (opened) {
      return (
        <ProfileForm
          key={opened.revision}
          profile={opened.profile}
          onSubmit={(input) => update.mutateAsync(input)}
          onSaved={(profile) => {
            setOpened((old) => old && { ...old, profile });
            notifications.show({ message: 'Your profile was saved.' });
          }}
          onReload={reload}
        />
      );
    }
    if (!query.error || query.isFetching) return <LoadingState />;
    if (codeOf(query.error) === 'RESOURCE_NOT_FOUND') {
      return (
        <EmptyState
          title="No company profile found"
          description="There is no profile for your account."
          action={
            <Button variant="default" onClick={() => void query.refetch()}>
              Try again
            </Button>
          }
        />
      );
    }
    return <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />;
  };

  return (
    <Stack>
      <Title order={2}>Company profile</Title>
      {content()}
    </Stack>
  );
}
