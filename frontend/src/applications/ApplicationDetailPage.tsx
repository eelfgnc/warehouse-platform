import { Alert, Button, Group, Modal, Stack, Table, Text, Textarea, Title } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { applyProblemToForm } from '../api/problemForm';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { formatDateTime } from '../products/labels';
import { useApplication, useDecideApplication } from './api';
import { APPLICATIONS_PATH } from './paths';
import { StatusBadge } from './StatusBadge';
import type { Application, ProvisioningStatus } from './types';

const PROVISIONING: Record<ProvisioningStatus, { color: string; text: string }> = {
  PENDING: { color: 'blue', text: 'The seller account is being set up.' },
  SYNCED: { color: 'green', text: 'The seller account is ready to use.' },
  FAILED: { color: 'red', text: 'The seller account could not be set up.' },
};
const MAX_REASON = 1000;

/** UC-SELLER-003, with the decisions of UC-SELLER-004 and UC-SELLER-005 while the application is pending. */
export function ApplicationDetailPage() {
  const { applicationId = '' } = useParams();
  const query = useApplication(applicationId);
  // The application as it was when a dialog opened: exactly this version is decided on.
  const [deciding, setDeciding] = useState<{ action: 'approve' | 'reject'; on: Application }>();
  const application = query.data;

  if (!application) {
    return query.error ? (
      <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
    ) : (
      <LoadingState />
    );
  }

  const { address } = application;
  const rows: [string, React.ReactNode][] = [
    ['Contact', application.contactName],
    ['E-mail', application.applicantEmail ?? '-'],
    ['Phone', application.phone],
    ['Tax number', application.taxNumber ?? '-'],
    [
      'Address',
      [
        address.line1,
        address.line2,
        [address.postalCode, address.city].filter(Boolean).join(' '),
        address.region,
        address.country,
      ]
        .filter(Boolean)
        .join(', '),
    ],
    ['Submitted', formatDateTime(application.submittedAt)],
    ...(application.decidedAt
      ? [['Decided', formatDateTime(application.decidedAt)] as [string, string]]
      : []),
    ...(application.rejectionReason
      ? [['Reason for the rejection', application.rejectionReason] as [string, string]]
      : []),
    ...(application.sellerId ? [['Seller ID', application.sellerId] as [string, string]] : []),
  ];
  const provisioning =
    application.provisioningStatus && PROVISIONING[application.provisioningStatus];
  const close = () => setDeciding(undefined);

  return (
    <Stack>
      <Group justify="space-between">
        <Group>
          <Title order={2}>{application.companyName}</Title>
          <StatusBadge status={application.status} />
        </Group>
        <Group>
          <Button component={Link} to={APPLICATIONS_PATH} variant="default">
            Back to applications
          </Button>
          {application.status === 'PENDING' && (
            <>
              <Button
                color="red"
                variant="outline"
                onClick={() => setDeciding({ action: 'reject', on: application })}
              >
                Reject
              </Button>
              <Button onClick={() => setDeciding({ action: 'approve', on: application })}>
                Approve
              </Button>
            </>
          )}
        </Group>
      </Group>
      {provisioning && <Alert color={provisioning.color}>{provisioning.text}</Alert>}
      <Table variant="vertical" layout="fixed" withTableBorder>
        <Table.Tbody>
          {rows.map(([label, value]) => (
            <Table.Tr key={label}>
              <Table.Th w={220}>{label}</Table.Th>
              <Table.Td style={{ overflowWrap: 'anywhere', whiteSpace: 'pre-line' }}>
                {value}
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
      <Modal
        opened={deciding !== undefined}
        onClose={close}
        title={deciding?.action === 'reject' ? 'Reject application' : 'Approve application'}
      >
        {deciding && <DecisionForm {...deciding} current={application} onClose={close} />}
      </Modal>
    </Stack>
  );
}

interface DecisionFormProps {
  action: 'approve' | 'reject';
  /** The version the admin has seen. */
  on: Application;
  /** The newest version known, e.g. after a conflict. */
  current: Application;
  onClose: () => void;
}

function DecisionForm({ action, on, current, onClose }: DecisionFormProps) {
  const decide = useDecideApplication();
  const [errors, setErrors] = useState<string[]>([]);
  const rejecting = action === 'reject';
  const form = useForm({
    initialValues: { reason: '' },
    validate: {
      reason: (value) => {
        if (!rejecting) return null;
        if (!value.trim()) return 'Enter a reason for the rejection.';
        return value.trim().length > MAX_REASON ? `At most ${MAX_REASON} characters` : null;
      },
    },
  });
  const outdated = !decide.isPending && !decide.isSuccess && current.version !== on.version;

  const submit = form.onSubmit(({ reason }) => {
    setErrors([]);
    decide.mutate(
      { application: on, reason: rejecting ? reason.trim() : undefined },
      {
        onSuccess: (decided) => {
          onClose();
          notifications.show({
            message: `The application of ${decided.companyName} was ${rejecting ? 'rejected' : 'approved'}.`,
          });
        },
        onError: (error) => setErrors(applyProblemToForm(form, error, ['reason'])),
      },
    );
  });

  return (
    <form onSubmit={submit} noValidate>
      <Stack>
        {outdated ? (
          <Alert color="blue" role="alert">
            {current.status === 'PENDING'
              ? 'This application has changed. Close this dialog and check it again.'
              : 'This application has already been decided.'}
          </Alert>
        ) : (
          errors.map((message) => (
            <Alert key={message} color="red" role="alert">
              {message}
            </Alert>
          ))
        )}
        {rejecting ? (
          <Textarea
            label="Reason"
            description="The applicant can read this text and may apply again."
            required
            autosize
            minRows={3}
            {...form.getInputProps('reason')}
          />
        ) : (
          <Text>
            {on.companyName} becomes a seller and can use the platform as soon as the account is set
            up. This cannot be undone.
          </Text>
        )}
        <Group justify="flex-end">
          <Button variant="default" onClick={onClose}>
            Cancel
          </Button>
          <Button
            type="submit"
            color={rejecting ? 'red' : undefined}
            disabled={outdated}
            loading={decide.isPending}
          >
            {rejecting ? 'Reject application' : 'Approve application'}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
