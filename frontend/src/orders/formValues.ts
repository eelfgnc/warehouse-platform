import { formRootRule } from '@mantine/form';
import {
  ADDRESS_FIELDS,
  addressValidation,
  optional,
  required,
  toAddress,
  toAddressValues,
} from '../address/address';
import { compactPhone, phoneValidation } from '../address/phone';
import { STAFF_FIELD_RULES } from '../staff/fieldRules';
import type { CreateOrderInput } from './types';

// The limits of UC-FULFILLMENT-001 (TL-12).
export const MAX_LINES = 100;
const MAX_QUANTITY = 100_000;

export interface LineValues {
  /** Identifies the row while the form is open; not sent. */
  key: string;
  productId: string;
  sku: string;
  productName: string;
  quantity: number | string;
}

export function emptyValues() {
  return {
    externalOrderReference: '',
    salesChannel: '',
    recipient: { name: '', phone: '', email: '', address: toAddressValues() },
    lines: [] as LineValues[],
  };
}

export type OrderValues = ReturnType<typeof emptyValues>;

/** The request body; an empty optional field is left out. */
export function toInput(values: OrderValues): CreateOrderInput {
  const { recipient } = values;
  return {
    externalOrderReference: values.externalOrderReference.trim() || undefined,
    salesChannel: values.salesChannel.trim() || undefined,
    recipient: {
      name: recipient.name.trim(),
      phone: compactPhone(recipient.phone),
      email: recipient.email.trim(),
      address: toAddress(recipient.address),
    },
    lines: values.lines.map((line) => ({
      productId: line.productId,
      quantity: Number(line.quantity),
    })),
  };
}

function quantity(value: number | string) {
  // first: the input reports a number beyond the safe integers as text
  if (Number(value) > MAX_QUANTITY) return `At most ${MAX_QUANTITY.toLocaleString('en-US')}`;
  return typeof value === 'number' && Number.isInteger(value) && value >= 1
    ? null
    : 'Enter a whole number of at least 1';
}

export const validation = {
  externalOrderReference: optional(100),
  salesChannel: optional(100),
  recipient: {
    name: required('the name', 200),
    phone: phoneValidation,
    email: STAFF_FIELD_RULES.email,
    address: addressValidation,
  },
  lines: {
    [formRootRule]: (lines: LineValues[]) => (lines.length === 0 ? 'Add a product' : null),
    quantity,
  },
};

export const FIELDS = [
  'externalOrderReference',
  'salesChannel',
  'recipient.name',
  'recipient.phone',
  'recipient.email',
  ...ADDRESS_FIELDS.map((path) => `recipient.${path}`),
  'lines',
  'lines.*.productId',
  'lines.*.quantity',
];
