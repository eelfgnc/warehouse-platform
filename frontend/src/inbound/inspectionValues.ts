import { mapProblemErrors } from '../api/problemForm';
import { REJECTION_REASONS } from './labels';
import { toCount } from './receiptValues';
import type { InspectionInput, RejectionReason, StaffShipment, StaffShipmentLine } from './types';

/** A number field: empty until typed; text that is no usable number stays text. */
type Count = number | string;

export interface UnitValues {
  rejected: boolean;
  manufacturerSerial: string;
  /** Empty: no reason for this unit, which is allowed. */
  reason: RejectionReason | '';
}

export interface LineValues {
  acceptedQuantity: Count;
  rejectedQuantity: Count;
  reasons: Record<RejectionReason, { quantity: Count; note: string }>;
  /** Without it no `units[]` is sent: the server then takes the accepted units first (A4). */
  enterUnits: boolean;
  units: UnitValues[];
}

export interface InspectionValues {
  lines: LineValues[];
  quarantineLocationId: string | null;
}

export const isSerialized = (line: StaffShipmentLine) => line.trackingMode === 'SERIALIZED';
export const received = (line: StaffShipmentLine) => line.receivedQuantity ?? 0;

function emptyLine(line: StaffShipmentLine): LineValues {
  const nothing = received(line) === 0;
  return {
    // no prefill: the accepted quantity is counted, not confirmed by accident
    acceptedQuantity: nothing ? 0 : '',
    rejectedQuantity: 0,
    reasons: Object.fromEntries(
      REJECTION_REASONS.map((code) => [code, { quantity: '', note: '' }]),
    ) as LineValues['reasons'],
    enterUnits: false,
    units: isSerialized(line)
      ? Array.from({ length: received(line) }, () => ({
          rejected: false,
          manufacturerSerial: '',
          reason: '' as const,
        }))
      : [],
  };
}

export const emptyInspection = (shipment: StaffShipment): InspectionValues => ({
  lines: shipment.lines.map(emptyLine),
  quarantineLocationId: null,
});

/** Whether any line rejects something, which needs a quarantine location (BR-3). */
export const hasRejections = (values: InspectionValues) =>
  values.lines.some((line) => (toCount(line.rejectedQuantity) ?? 0) > 0);

/** The reasons of a line that have a quantity, or none if nothing is rejected. */
export function chosenReasons(line: LineValues): RejectionReason[] {
  if (!toCount(line.rejectedQuantity)) return [];
  return REJECTION_REASONS.filter((code) => {
    const { quantity } = line.reasons[code];
    return quantity !== '' && toCount(quantity) !== 0;
  });
}

const WHOLE_NUMBER = 'Enter a whole number';

function checkUnits(
  line: LineValues,
  rejected: number,
  path: string,
  errors: Record<string, string>,
) {
  const marked = line.units.filter((unit) => unit.rejected).length;
  if (marked !== rejected) {
    errors[`${path}.units`] =
      `Mark as many units as rejected: ${rejected} rejected, ${marked} marked.`;
  }
  const left = new Map(
    chosenReasons(line).map((code) => [code, toCount(line.reasons[code].quantity) ?? 0]),
  );
  const serials = new Set<string>();
  line.units.forEach((unit, index) => {
    const serial = unit.manufacturerSerial.trim();
    if (serial && serials.has(serial)) {
      errors[`${path}.units.${index}.manufacturerSerial`] =
        'This serial number is already used on this line';
    }
    serials.add(serial);
    if (!unit.rejected || unit.reason === '') return;
    const rest = left.get(unit.reason);
    if (rest === undefined) {
      errors[`${path}.units.${index}.reason`] =
        'Choose again: the line no longer counts this reason';
    } else if (rest === 0) {
      errors[`${path}.units.${index}.reason`] = 'More units have this reason than it counts';
    } else {
      left.set(unit.reason, rest - 1);
    }
  });
}

function checkLine(
  line: StaffShipmentLine,
  values: LineValues,
  path: string,
  errors: Record<string, string>,
) {
  const accepted = toCount(values.acceptedQuantity);
  const rejected = toCount(values.rejectedQuantity);
  if (accepted === undefined) {
    errors[`${path}.acceptedQuantity`] =
      values.acceptedQuantity === '' ? 'Enter the accepted quantity' : WHOLE_NUMBER;
  }
  if (rejected === undefined) {
    errors[`${path}.rejectedQuantity`] =
      values.rejectedQuantity === '' ? 'Enter the rejected quantity (0 if none)' : WHOLE_NUMBER;
  }
  if (accepted === undefined || rejected === undefined) return;
  if (accepted + rejected !== received(line)) {
    errors[`${path}.acceptedQuantity`] =
      `Accepted and rejected must add up to ${received(line).toLocaleString('en-US')}`;
    return;
  }

  if (rejected > 0) {
    let sum = 0;
    for (const code of REJECTION_REASONS) {
      const { quantity, note } = values.reasons[code];
      if (quantity === '') continue;
      const count = toCount(quantity);
      if (count === undefined) errors[`${path}.reasons.${code}.quantity`] = WHOLE_NUMBER;
      sum += count ?? 0;
      if (code === 'OTHER' && count && !note.trim()) {
        errors[`${path}.reasons.${code}.note`] = 'Add a note for the reason Other';
      }
    }
    if (sum !== rejected) {
      errors[`${path}.rejections`] =
        `The quantities of the reasons must add up to ${rejected.toLocaleString('en-US')}; they add up to ${sum.toLocaleString('en-US')}.`;
    }
  }
  if (values.enterUnits) checkUnits(values, rejected, path, errors);
}

/** The rules of UC-INBOUND-009 that need no server; the server checks all of them again. */
export const inspectionValidation =
  (shipment: StaffShipment) =>
  (values: InspectionValues): Record<string, string> => {
    const errors: Record<string, string> = {};
    shipment.lines.forEach((line, index) => {
      const entered = values.lines[index];
      if (entered) checkLine(line, entered, `lines.${index}`, errors);
    });
    if (hasRejections(values) && !values.quarantineLocationId) {
      errors.quarantineLocationId = 'Select where the rejected goods go';
    }
    return errors;
  };

/** Only for validated values. Lines and units keep their order, which server errors rely on. */
export function toInspection(
  values: InspectionValues,
  shipment: StaffShipment,
  photosOf: (lineId: string) => string[] = () => [],
): InspectionInput {
  return {
    version: shipment.version,
    ...(hasRejections(values) && values.quarantineLocationId
      ? { quarantineLocationId: values.quarantineLocationId }
      : {}),
    lines: shipment.lines.map((line, index) => {
      const entered = values.lines[index] ?? emptyLine(line);
      const units = entered.enterUnits && entered.units.length > 0;
      const attachmentIds = photosOf(line.id);
      return {
        lineId: line.id,
        acceptedQuantity: Number(entered.acceptedQuantity),
        rejectedQuantity: Number(entered.rejectedQuantity),
        rejections: chosenReasons(entered).map((reasonCode) => {
          const note = entered.reasons[reasonCode].note.trim();
          return {
            reasonCode,
            quantity: Number(entered.reasons[reasonCode].quantity),
            ...(note ? { note } : {}),
          };
        }),
        ...(units
          ? {
              units: entered.units.map((unit) => {
                const serial = unit.manufacturerSerial.trim();
                return {
                  outcome: unit.rejected ? ('REJECTED' as const) : ('ACCEPTED' as const),
                  ...(serial ? { manufacturerSerial: serial } : {}),
                  ...(unit.rejected && unit.reason ? { reasonCode: unit.reason } : {}),
                };
              }),
            }
          : {}),
        ...(attachmentIds.length ? { attachmentIds } : {}),
      };
    }),
  };
}

const SERVER_FIELDS = [
  'quarantineLocationId',
  'lines.*.acceptedQuantity',
  'lines.*.rejectedQuantity',
  'lines.*.rejections',
  'lines.*.rejections.*.reasonCode',
  'lines.*.rejections.*.quantity',
  'lines.*.rejections.*.note',
  'lines.*.units',
  'lines.*.units.*.outcome',
  'lines.*.units.*.manufacturerSerial',
  'lines.*.units.*.reasonCode',
  'lines.*.attachmentIds',
  'lines.*.attachmentIds.*',
];

/** A server path as a form path: the request lists only the chosen reasons, the form all of them. */
function toFormField(path: string, input: InspectionInput): string {
  const rejection = /^lines\.(\d+)\.rejections\.(\d+)\.(\w+)$/.exec(path);
  if (rejection) {
    const [, line, index, field] = rejection;
    const code = input.lines[Number(line)]?.rejections?.[Number(index)]?.reasonCode;
    if (!code) return `lines.${line}.rejections`;
    return `lines.${line}.reasons.${code}.${field === 'note' ? 'note' : 'quantity'}`;
  }
  return path.replace(/(units\.\d+)\.reasonCode$/, '$1.reason').replace(/\.outcome$/, '.rejected');
}

/** The field errors (form paths) and general messages of a refused inspection. */
export function inspectionProblem(error: unknown, input: InspectionInput) {
  const { fieldErrors, unmapped } = mapProblemErrors(error, SERVER_FIELDS);
  return {
    fieldErrors: Object.fromEntries(
      Object.entries(fieldErrors).map(([path, message]) => [toFormField(path, input), message]),
    ),
    messages: unmapped,
  };
}
