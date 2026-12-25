import {
  Alert,
  Anchor,
  Button,
  Fieldset,
  Group,
  Radio,
  Select,
  SimpleGrid,
  Stack,
  Text,
  Textarea,
  TextInput,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useCallback, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { codeOf, isUnconfirmed } from '../api/outcome';
import { ApiError } from '../api/problem';
import { AttachmentUploader } from '../attachments/AttachmentUploader';
import { refusedFiles } from '../attachments/errors';
import { useAttachmentUploads } from '../attachments/useAttachmentUploads';
import { UnsavedChangesGuard } from '../components/UnsavedChangesGuard';
import { keepEnter, useIsMounted } from '../inbound/formHelpers';
import { REJECTION_REASON_LABELS, REJECTION_REASONS } from '../inbound/labels';
import { QuarantineLocationSelect } from '../inbound/QuarantineLocationSelect';
import { useQuarantineLocations, useReloadLocations } from '../locations/api';
import { useReservedBarcodes } from '../stock-moves/api';
import { BarcodeList } from '../stock-moves/BarcodeList';
import { count } from '../stock-moves/moveValues';
import { useScannerFocus } from '../stock-moves/useScannerFocus';
import { STAFF_UNITS_PATH } from '../stock/staffPaths';
import { useCreateAdjustment, useLostBarcodes, useReloadAfterAdjustment } from './api';
import {
  adjustmentProblem,
  adjustmentValidation,
  deltaOf,
  emptyAdjustment,
  hasEntries,
  MAX_NOTE,
  MAX_SELLER_NOTE,
  MAX_UNITS,
  stockProblem,
  toAdjustmentInput,
  type AdjustmentProblem,
  type AdjustmentValues,
} from './adjustmentValues';
import { AdjustmentSummary } from './AdjustmentSummary';
import { ConfirmAdjustment } from './ConfirmAdjustment';
import { REASON_HELP, REASON_LABELS, REASONS, changeText } from './labels';
import { ADJUSTMENTS_PATH } from './paths';
import type { AdjustmentInput, Source } from './types';

interface Attempt {
  input: AdjustmentInput;
  key: string;
}

const PHOTOS = 'damage';

const WORDS = {
  units: 'to adjust',
  full: `one adjustment holds at most ${count(MAX_UNITS)} units. Save these first.`,
};

interface Props {
  source: Source;
  /** The location cannot be adjusted; entries are kept all the same. */
  blocked: boolean;
  checking: boolean;
  checkFailed: boolean;
  /** Reads the stock again. */
  onRecheck: () => void;
}

export function AdjustmentForm({ source, blocked, checking, checkFailed, onRecheck }: Props) {
  const navigate = useNavigate();
  const create = useCreateAdjustment();
  const reload = useReloadAfterAdjustment();
  const reloadLocations = useReloadLocations();
  const reservedBarcodes = useReservedBarcodes();
  const lostBarcodes = useLostBarcodes();
  const photos = useAttachmentUploads({ sellerId: source.sellerId });
  const quarantine = useQuarantineLocations(source.warehouseId);
  const [problem, setProblem] = useState<AdjustmentProblem>();
  /** Sent without an answer that tells whether the stock was changed. */
  const [unconfirmed, setUnconfirmed] = useState<Attempt>();
  /** Open while set: the stock as it was when the confirmation was asked for. */
  const [reviewed, setReviewed] = useState<Source>();
  const [tried, setTried] = useState(false);
  const form = useForm<AdjustmentValues>({
    initialValues: emptyAdjustment(),
    validate: adjustmentValidation(source),
  });
  // the loading state of the button alone does not stop a second tap
  const inFlight = useRef(false);
  const completed = useRef(false);
  const [saving, setSaving] = useState(false);
  const mounted = useIsMounted();
  const scanField = useRef<HTMLInputElement>(null);
  useScannerFocus(scanField);

  const serialized = source.trackingMode === 'SERIALIZED';
  const locked = saving || unconfirmed !== undefined;
  const values = form.getValues();
  const { reason } = values;
  const damaged = reason === 'DAMAGED';
  const delta = deltaOf(values, source);
  const { getValues } = form;
  const { hasFiles } = photos;
  const hasChanges = useCallback(
    () => !completed.current && (hasFiles() || hasEntries(getValues())),
    [getValues, hasFiles],
  );
  const photoProblem = tried && damaged ? photos.problem() : undefined;

  const change = <K extends keyof AdjustmentValues>(field: K, value: AdjustmentValues[K]) => {
    form.setFieldValue(field, value as never);
    form.clearFieldError(field);
    setProblem(undefined);
  };

  const markRows = async (input: AdjustmentInput, code: string | undefined) => {
    try {
      let rows: [string, string][] = [];
      if (code === 'RESERVED_STOCK_PROTECTED') {
        const reserved = await reservedBarcodes(input.productId, input.locationId);
        rows = (input.unitBarcodes ?? [])
          .filter((barcode) => reserved.has(barcode))
          .map((barcode) => [barcode, 'Reserved for an order: it cannot be adjusted']);
      } else if (code === 'UNIT_WAREHOUSE_MISMATCH') {
        const lost = await lostBarcodes(input.productId, source.warehouseId);
        rows = (input.unitBarcodes ?? [])
          .filter((barcode) => !lost.has(barcode))
          .map((barcode) => [barcode, 'Written off in another warehouse']);
      } else return;
      if (mounted.current) {
        setProblem((current) => current && { ...current, rows: Object.fromEntries(rows) });
      }
    } catch {
      // the message about the refusal is shown all the same
    }
  };

  const send = async (attempt: Attempt) => {
    if (inFlight.current || completed.current) return;
    inFlight.current = true;
    setSaving(true);
    setProblem(undefined);
    try {
      const adjustment = await create.mutateAsync(attempt);
      completed.current = true;
      reload();
      notifications.show({
        message: `${adjustment.sku}: ${changeText(adjustment.quantityDelta)}. The adjustment is saved.`,
      });
      // whoever has left the page while it was saving stays where they are
      if (mounted.current) {
        void navigate(`${ADJUSTMENTS_PATH}/${adjustment.adjustmentId}`, { replace: true });
      }
    } catch (error) {
      const status = error instanceof ApiError ? error.httpStatus : undefined;
      // a refused sign-in or rate limit says nothing about the attempt before
      const unknown =
        isUnconfirmed(error) || (attempt === unconfirmed && (status === 401 || status === 429));
      setUnconfirmed(unknown ? attempt : undefined);
      if (unknown) photos.keep(attempt.input.attachmentIds ?? []);
      else photos.markInvalid(refusedFiles(error, () => attempt.input.attachmentIds));
      setProblem(adjustmentProblem(error, attempt.input));
      // someone else may have changed what the location holds
      reload();
      const code = codeOf(error);
      if (code === 'INVALID_LOCATION' || code === 'QUARANTINE_LOCATION_REQUIRED') {
        if (code === 'QUARANTINE_LOCATION_REQUIRED') {
          form.setFieldValue('quarantineLocationId', null);
        }
        reloadLocations();
      }
      if (attempt.input.unitBarcodes) void markRows(attempt.input, code);
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  const review = () => {
    if (photoBlocks()) return;
    setReviewed(source);
    onRecheck();
  };
  const photoBlocks = () => form.getValues().reason === 'DAMAGED' && photos.problem() !== undefined;

  const confirm = () => {
    setReviewed(undefined);
    const entered = form.getValues();
    // the numbers may have changed while the confirmation was open
    if (!form.validate().hasErrors && !photoBlocks()) {
      // every new confirmation is its own adjustment, also with the same content as the one before
      void send({
        input: toAdjustmentInput(entered, source, photos.ids(PHOTOS)),
        key: crypto.randomUUID(),
      });
    }
  };

  const incomplete = Object.values(form.errors).some(Boolean);
  const reasons = serialized ? REASONS.filter((r) => r !== 'COUNT_CORRECTION') : REASONS;
  const unitsLink = `${STAFF_UNITS_PATH}?productId=${source.productId}`;
  const preview = delta !== undefined && !stockProblem(delta, source);

  return (
    <form
      noValidate
      onSubmit={(event) => {
        setProblem(undefined);
        setTried(true);
        form.onSubmit(review)(event);
      }}
      // Enter in a field must not ask for the confirmation
      onKeyDown={keepEnter}
    >
      <UnsavedChangesGuard hasChanges={hasChanges} saving={saving} subject="this adjustment" />
      <Stack>
        {/* what is typed during a save would be lost; an unconfirmed attempt is sent unchanged */}
        <Fieldset variant="unstyled" disabled={locked} miw={0}>
          <Stack>
            <Radio.Group
              label="Reason"
              withAsterisk
              value={reason}
              onChange={(value) => change('reason', value as AdjustmentValues['reason'])}
              error={form.errors.reason}
            >
              <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="xs" mt={4}>
                {reasons.map((r) => (
                  <Radio.Card key={r} value={r} p="sm" mih={44} disabled={locked}>
                    <Group wrap="nowrap" align="flex-start">
                      <Radio.Indicator />
                      <div>
                        <Text fw={700}>{REASON_LABELS[r]}</Text>
                        <Text size="sm">{REASON_HELP[r]}</Text>
                      </div>
                    </Group>
                  </Radio.Card>
                ))}
              </SimpleGrid>
            </Radio.Group>

            {reason && (
              <>
                {reason === 'COUNT_CORRECTION' && (
                  <Radio.Group
                    label="Add or remove?"
                    withAsterisk
                    value={values.direction}
                    onChange={(value) =>
                      change('direction', value as AdjustmentValues['direction'])
                    }
                    error={form.errors.direction}
                  >
                    <Group>
                      <Radio value="add" color="teal" label="+ Add (counted more)" />
                      <Radio value="remove" color="red" label="− Remove (counted fewer)" />
                    </Group>
                  </Radio.Group>
                )}

                {serialized ? (
                  <Stack gap="xs">
                    <Text size="sm">
                      {reason === 'FOUND' ? (
                        <>
                          Scan the units that turned up. Only units written off as lost in this
                          warehouse can be found.
                        </>
                      ) : (
                        <>
                          Scan the {damaged ? 'damaged' : 'missing'} units. Only available units
                          recorded at {source.locationCode ?? 'this location'} can be taken.
                        </>
                      )}
                    </Text>
                    <Group>
                      {/* a new tab, so that the scanned units are not lost */}
                      <Anchor
                        component={Link}
                        target="_blank"
                        display="inline-flex"
                        mih={44}
                        style={{ alignItems: 'center' }}
                        to={
                          reason === 'FOUND'
                            ? `${unitsLink}&warehouseId=${source.warehouseId}&status=LOST`
                            : `${unitsLink}&locationId=${source.locationId}`
                        }
                      >
                        {reason === 'FOUND'
                          ? 'Show the lost units (new tab)'
                          : 'Show the units here (new tab)'}
                      </Anchor>
                    </Group>
                    <BarcodeList
                      barcodes={values.barcodes}
                      problems={problem?.rows ?? {}}
                      scan={values.scan}
                      error={form.errors.scan ?? problem?.fields.scan}
                      disabled={locked}
                      inputRef={scanField}
                      max={MAX_UNITS}
                      words={WORDS}
                      onScanText={(text) => {
                        form.setFieldValue('scan', text);
                        form.clearFieldError('scan');
                      }}
                      // marks stay at their rows when another one is removed
                      onChange={(barcodes) => {
                        form.setFieldValue('barcodes', barcodes);
                        form.clearFieldError('barcodes');
                      }}
                    />
                  </Stack>
                ) : (
                  <TextInput
                    label={
                      reason === 'FOUND'
                        ? 'Quantity to add'
                        : reason === 'COUNT_CORRECTION'
                          ? 'Difference, without sign'
                          : 'Quantity to remove'
                    }
                    withAsterisk
                    inputMode="numeric"
                    autoComplete="off"
                    w={260}
                    value={values.quantity}
                    error={form.errors.quantity ?? problem?.fields.quantity}
                    errorProps={{ role: 'alert' }}
                    onChange={(e) => change('quantity', e.currentTarget.value)}
                  />
                )}

                {damaged && (
                  <Stack>
                    <Select
                      label="What is wrong with the goods?"
                      placeholder="Select a damage reason"
                      withAsterisk
                      maw={360}
                      data={REJECTION_REASONS.map((code) => ({
                        value: code,
                        label: REJECTION_REASON_LABELS[code],
                      }))}
                      value={values.damageReason}
                      onChange={(value) =>
                        change('damageReason', value as AdjustmentValues['damageReason'])
                      }
                      error={form.errors.damageReason ?? problem?.fields.damageReason}
                    />
                    <QuarantineLocationSelect
                      warehouseId={source.warehouseId}
                      value={values.quarantineLocationId}
                      onChange={(value) => change('quarantineLocationId', value)}
                      error={
                        form.errors.quarantineLocationId ?? problem?.fields.quarantineLocationId
                      }
                      without="damaged goods cannot be recorded"
                    />
                    <AttachmentUploader
                      uploads={photos}
                      group={PHOTOS}
                      label="Photos of the damage"
                      disabled={locked}
                      error={photoProblem ?? problem?.fields.photos}
                    />
                    <Alert color="blue" title="What happens next">
                      Take the goods to the quarantine location. They go into a new quarantine lot,
                      and the seller is asked whether to dispose of them or to have them returned.
                    </Alert>
                  </Stack>
                )}

                <Textarea
                  label="Staff note"
                  description="Required. For staff only, the seller never sees it."
                  withAsterisk
                  maxLength={MAX_NOTE}
                  autosize
                  minRows={2}
                  value={values.note}
                  onChange={(e) => change('note', e.currentTarget.value)}
                  error={form.errors.note ?? problem?.fields.note}
                />
                <Textarea
                  label="Note to the seller"
                  description={`${
                    values.damageReason === 'OTHER' && damaged
                      ? 'Required for “Other”.'
                      : 'Optional.'
                  } The seller sees this text in the notification${
                    damaged ? ' and on the quarantine lot' : ''
                  }.`}
                  withAsterisk={damaged && values.damageReason === 'OTHER'}
                  maxLength={MAX_SELLER_NOTE}
                  autosize
                  minRows={2}
                  value={values.sellerNote}
                  onChange={(e) => change('sellerNote', e.currentTarget.value)}
                  error={form.errors.sellerNote ?? problem?.fields.sellerNote}
                />
              </>
            )}
          </Stack>
        </Fieldset>

        {preview && <AdjustmentSummary source={source} delta={delta} />}

        {/* next to the button, where the manager is looking */}
        {problem && (
          <Alert
            color="red"
            role="alert"
            title={
              unconfirmed
                ? 'We could not confirm that the stock was changed'
                : 'The stock was not changed'
            }
          >
            <Stack gap="xs">
              {problem.messages.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {unconfirmed && (
                <span>
                  Sending it again does not change the stock twice. Before you change your entries,
                  check the history of adjustments.
                </span>
              )}
            </Stack>
          </Alert>
        )}
        {!problem && incomplete && (
          <Alert color="red" role="alert" title="The adjustment is not complete">
            Check the marked fields.
          </Alert>
        )}

        <Group>
          {unconfirmed ? (
            <>
              <Button loading={saving} onClick={() => void send(unconfirmed)}>
                Send again
              </Button>
              <Button
                variant="default"
                disabled={saving}
                onClick={() => {
                  setUnconfirmed(undefined);
                  setProblem(undefined);
                }}
              >
                Change my entries
              </Button>
              <Button
                component={Link}
                to={`${ADJUSTMENTS_PATH}?productId=${source.productId}`}
                variant="default"
              >
                Check the history
              </Button>
            </>
          ) : (
            <Button type="submit" loading={saving} disabled={blocked || !reason}>
              Review adjustment
            </Button>
          )}
        </Group>
      </Stack>

      {reviewed && delta !== undefined && (
        <ConfirmAdjustment
          opened
          values={values}
          delta={delta}
          source={source}
          reviewed={reviewed}
          photos={photos.ids(PHOTOS).length}
          quarantineCode={quarantine.data?.find((l) => l.id === values.quarantineLocationId)?.code}
          checking={checking}
          checkFailed={checkFailed}
          onConfirm={confirm}
          onClose={() => setReviewed(undefined)}
        />
      )}
    </form>
  );
}
