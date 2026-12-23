import { Alert, Button, Group, Stack, Text, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useRef, useState } from 'react';
import { useAuth } from 'react-oidc-context';
import { Navigate } from 'react-router-dom';
import { ApiError } from '../api/problem';
import { errorMessage } from '../api/problemMessages';
import { useCurrentUser } from '../auth/useCurrentUser';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { formatDateTime } from '../products/labels';
import {
  useOwnApplication,
  useReloadOwnApplication,
  useSubmitApplication,
  type ApplicationInput,
  type OwnApplication,
} from './api';
import { ApplicationForm } from './ApplicationForm';

/** The only area of users without a role: apply as a seller and follow the application (UC-SELLER-001, 002). */
export default function ApplicantArea() {
  const user = useCurrentUser();
  // also the way out after an approval: the renewed token carries the SELLER role
  return user && user.roles.length > 0 ? <Navigate to="/" replace /> : <OwnApplicationPage />;
}

function OwnApplicationPage() {
  const query = useOwnApplication();
  // the rejected application that is being replaced: a later rejection must show its reason first
  const [replacing, setReplacing] = useState<string>();
  const application = query.data;

  if (application === undefined) {
    return query.error ? (
      <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
    ) : (
      <LoadingState />
    );
  }
  const showForm =
    application === null || (application.status === 'REJECTED' && application.id === replacing);
  return (
    <Stack maw={720}>
      <Title order={2}>{showForm ? 'Apply as a seller' : 'Your seller application'}</Title>
      {showForm ? (
        <Apply
          previous={application ?? undefined}
          onCancel={application ? () => setReplacing(undefined) : undefined}
        />
      ) : (
        <Status application={application} onApplyAgain={() => setReplacing(application.id)} />
      )}
    </Stack>
  );
}

function Apply({ previous, onCancel }: { previous?: OwnApplication; onCancel?: () => void }) {
  const send = useSubmitApplication();
  const reload = useReloadOwnApplication();
  // Sending the same content again (e.g. after a lost connection) must not count as a second application.
  const attempt = useRef({ content: '', key: '' });

  const submit = async (input: ApplicationInput) => {
    const content = JSON.stringify(input);
    if (attempt.current.content !== content) {
      attempt.current = { content, key: crypto.randomUUID() };
    }
    try {
      await send.mutateAsync({ input, key: attempt.current.key });
    } catch (error) {
      const code = error instanceof ApiError ? error.problem?.code : undefined;
      if (code === 'APPLICATION_ALREADY_PENDING' || code === 'ALREADY_A_SELLER') {
        // sent in another tab, or decided in the meantime: show that application instead of the form
        notifications.show({ color: 'yellow', message: errorMessage(error) });
        await reload();
      }
      throw error;
    }
  };

  return (
    <>
      <Text c="dimmed">
        Tell us about your company. We check every application before the seller account is opened.
      </Text>
      <ApplicationForm previous={previous} onSubmit={submit} onCancel={onCancel} />
    </>
  );
}

function Status({
  application,
  onApplyAgain,
}: {
  application: OwnApplication;
  onApplyAgain: () => void;
}) {
  const sent = `${application.companyName}, sent on ${formatDateTime(application.submittedAt)}`;
  switch (application.status) {
    case 'PENDING':
      return (
        <>
          <Alert color="blue" title="Your application is being reviewed">
            You will see the decision here.
          </Alert>
          <Text c="dimmed">{sent}</Text>
        </>
      );
    case 'REJECTED':
      return (
        <>
          <Alert color="red" title="Your application was rejected">
            <Text style={{ overflowWrap: 'anywhere', whiteSpace: 'pre-line' }}>
              {application.rejectionReason}
            </Text>
          </Alert>
          <Text c="dimmed">{sent}</Text>
          <Group>
            <Button onClick={onApplyAgain}>Apply again</Button>
          </Group>
        </>
      );
    case 'APPROVED':
      return (
        <>
          <Alert color="green" title="Your application was approved">
            Your seller account is being set up. This usually takes less than a minute.
          </Alert>
          <Text c="dimmed">{sent}</Text>
          <ContinueAsSeller />
        </>
      );
  }
}

/** The SELLER role arrives with a new token, so ask for one instead of making the user sign in again. */
function ContinueAsSeller() {
  const auth = useAuth();
  const [checking, setChecking] = useState(false);
  const [notReady, setNotReady] = useState(false);

  const renew = async () => {
    setChecking(true);
    setNotReady(false);
    try {
      await auth.signinSilent();
    } finally {
      // with the role in the new token this page is already left
      setChecking(false);
      setNotReady(true);
    }
  };

  return (
    <>
      {notReady && (
        <Alert color="yellow" role="status">
          Your account is not ready yet. Please try again in a moment. If this does not help, log
          out and sign in again.
        </Alert>
      )}
      <Group>
        <Button loading={checking} onClick={() => void renew()}>
          Continue to the seller area
        </Button>
      </Group>
    </>
  );
}
