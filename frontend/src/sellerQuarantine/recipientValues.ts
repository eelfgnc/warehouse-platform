import {
  ADDRESS_FIELDS,
  addressValidation,
  required,
  toAddress,
  toAddressValues,
} from '../address/address';
import { compactPhone, phoneValidation } from '../address/phone';
import { STAFF_FIELD_RULES } from '../staff/fieldRules';
import type { DecisionInput, LotDecision } from './types';

export function emptyValues() {
  return {
    decision: '' as LotDecision | '',
    returnRecipient: { name: '', phone: '', email: '', address: toAddressValues() },
  };
}

export type DecisionValues = ReturnType<typeof emptyValues>;
export type RecipientValues = DecisionValues['returnRecipient'];

/** The recipient is only checked for a return: a disposal sends none. */
function forReturn(rule: (value: string) => string | null) {
  return (value: string, values: DecisionValues) =>
    values.decision === 'RETURN_TO_SELLER' ? rule(value) : null;
}

const { line1, line2, city, region } = addressValidation;

export const validation = {
  decision: (value: string) => (value ? null : 'Choose what happens to the goods'),
  returnRecipient: {
    name: forReturn(required('the name', 200)),
    phone: forReturn(phoneValidation),
    email: forReturn(STAFF_FIELD_RULES.email),
    address: {
      line1: forReturn(line1),
      line2: forReturn(line2),
      city: forReturn(city),
      // unlike in other addresses, a return needs it (UC-INVENTORY-006 BR-3)
      postalCode: forReturn(required('the postal code', 20)),
      region: forReturn(region),
      country: (value: string | null, values: DecisionValues) =>
        values.decision === 'RETURN_TO_SELLER' ? addressValidation.country(value) : null,
    },
  },
};

/** `postalCode` is validated above; `line2` and `region` stay optional. */
export const FIELDS = [
  'decision',
  'returnRecipient.name',
  'returnRecipient.phone',
  'returnRecipient.email',
  ...ADDRESS_FIELDS.map((path) => `returnRecipient.${path}`),
];

export function toInput(
  values: DecisionValues & { decision: LotDecision },
  version: number,
): DecisionInput {
  const { decision, returnRecipient: recipient } = values;
  if (decision === 'DISPOSE') return { version, decision };
  return {
    version,
    decision,
    returnRecipient: {
      name: recipient.name.trim(),
      phone: compactPhone(recipient.phone),
      email: recipient.email.trim(),
      address: { ...toAddress(recipient.address), postalCode: recipient.address.postalCode.trim() },
    },
  };
}
