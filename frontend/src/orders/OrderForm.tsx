import {
  Alert,
  Anchor,
  Button,
  Fieldset,
  Group,
  List,
  SimpleGrid,
  Stack,
  TextInput,
  Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { AddressFields } from '../address/AddressFields';
import { ApiError } from '../api/problem';
import { applyProblemToForm } from '../api/problemForm';
import { codeOf, isUnconfirmed } from '../inbound/outcome';
import { UnsavedChangesGuard } from '../inbound/UnsavedChangesGuard';
import { useCreateOrder } from './api';
import { emptyValues, FIELDS, toInput, validation, type OrderValues } from './formValues';
import { shortageReasonLabel } from './labels';
import { OrderLinesInput } from './OrderLinesInput';
import { lineIndex, lineMessages } from './outcome';

interface Failure {
  messages: string[];
  unconfirmed: boolean;
}

function FailureAlert({ failure, basePath }: { failure: Failure; basePath: string }) {
  const [first, ...rest] = failure.messages;
  return (
    <Alert
      color="red"
      role="alert"
      title={
        failure.unconfirmed
          ? 'We could not confirm that the order was created'
          : 'The order was not created'
      }
    >
      <Stack gap="xs" align="flex-start">
        <span>{first}</span>
        {rest.length > 0 && (
          <List size="sm" aria-label="Problems per product">
            {rest.map((message) => (
              <List.Item key={message}>{message}</List.Item>
            ))}
          </List>
        )}
        {failure.unconfirmed && (
          <span>
            Sending it again from this form without changes does not create a second order. Before
            you change or leave it,{' '}
            <Anchor component={Link} to={basePath} target="_blank" inherit>
              check your orders
            </Anchor>
            .
          </span>
        )}
      </Stack>
    </Alert>
  );
}

/** The recipient and the products of a new standard order. No warehouse is asked or shown. */
export function OrderForm({ basePath }: { basePath: string }) {
  const navigate = useNavigate();
  const create = useCreateOrder();
  const form = useForm({ initialValues: emptyValues(), validate: validation });
  const [failure, setFailure] = useState<Failure>();
  const [saving, setSaving] = useState(false);
  const saved = useRef(false);
  // the loading state of the button alone does not stop a second click while the page is changing
  const inFlight = useRef(false);
  const [initial] = useState(() => JSON.stringify(emptyValues()));
  const { getValues } = form;
  const hasChanges = useCallback(
    () => !saved.current && JSON.stringify(getValues()) !== initial,
    [getValues, initial],
  );

  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  // Disabling the fields during a save takes the focus away; give it back if the form stays.
  const focused = useRef<HTMLElement>(null);
  useEffect(() => {
    if (saving || !focused.current) return;
    if (document.activeElement === document.body) focused.current.focus();
    focused.current = null;
  }, [saving]);

  /** Returns the messages of the alert, after putting the errors on their fields. */
  const showErrors = (error: unknown, values: OrderValues): string[] => {
    if (codeOf(error) !== 'INSUFFICIENT_STOCK') return applyProblemToForm(form, error, FIELDS);
    const errors = error instanceof ApiError ? (error.problem?.errors ?? []) : [];
    form.setErrors(
      Object.fromEntries(
        errors.flatMap((e) => {
          const index = lineIndex(e.field);
          return index === undefined
            ? []
            : [[`lines.${index}.quantity`, shortageReasonLabel(e.code ?? 'INSUFFICIENT_STOCK')]];
        }),
      ),
    );
    return lineMessages(error, (index) => values.lines[index]?.sku);
  };

  const save = async (values: OrderValues) => {
    if (inFlight.current || saved.current) return;
    inFlight.current = true;
    setSaving(true);
    setFailure(undefined);
    focused.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    try {
      const order = await create.mutateAsync(toInput(values));
      saved.current = true;
      notifications.show({ message: `Order ${order.orderNumber} was created.` });
      // a seller who has left the form stays where they are
      if (mounted.current) void navigate(`${basePath}/${order.id}`, { replace: true });
    } catch (error) {
      const messages = showErrors(error, values);
      if (messages.length > 0) setFailure({ messages, unconfirmed: isUnconfirmed(error) });
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  return (
    <form noValidate onSubmit={(event) => form.onSubmit(save)(event)}>
      <UnsavedChangesGuard hasChanges={hasChanges} saving={saving} subject="this order" />
      <Stack maw={960}>
        {failure && <FailureAlert failure={failure} basePath={basePath} />}

        {/* what is typed during a save would be lost, and row errors would land on other rows */}
        <Fieldset variant="unstyled" disabled={saving} miw={0}>
          <Stack>
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput
                label="External reference"
                description="The order number on the marketplace"
                {...form.getInputProps('externalOrderReference')}
              />
              <TextInput
                label="Sales channel"
                description="For example Etsy"
                {...form.getInputProps('salesChannel')}
              />
            </SimpleGrid>

            <Title order={3}>Recipient</Title>
            <TextInput label="Name" withAsterisk {...form.getInputProps('recipient.name')} />
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput
                type="tel"
                label="Phone"
                description="With + and the country code"
                withAsterisk
                {...form.getInputProps('recipient.phone')}
              />
              <TextInput
                type="email"
                label="E-mail"
                description="Of the buyer"
                withAsterisk
                {...form.getInputProps('recipient.email')}
              />
            </SimpleGrid>
            <AddressFields inputProps={(path) => form.getInputProps(`recipient.${path}`)} />

            <Title order={3}>Products</Title>
            <OrderLinesInput form={form} />
          </Stack>
        </Fieldset>

        <Group>
          <Button type="submit" loading={saving}>
            Create order
          </Button>
          <Button component={Link} to={basePath} variant="default">
            Cancel
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
