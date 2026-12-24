import {
  ADDRESS_FIELDS,
  addressValidation,
  optional,
  required,
  toAddress,
  toAddressValues,
} from '../address/address';
import { compactPhone, phoneValidation } from '../address/phone';
import type { Profile, ProfileInput } from './api';

/** The company name is not here: a seller cannot change it (TL-27). */
export const FIELDS = ['contactName', 'phone', 'taxNumber', ...ADDRESS_FIELDS];

export const validation = {
  contactName: required('a contact person', 200),
  phone: phoneValidation,
  taxNumber: optional(50),
  address: addressValidation,
};

export function toValues(profile: Profile) {
  return {
    contactName: profile.contactName,
    phone: profile.phone,
    taxNumber: profile.taxNumber ?? '',
    address: toAddressValues(profile.address),
  };
}

export type ProfileValues = ReturnType<typeof toValues>;

/** The editable fields as sent; an empty optional field is left out, which clears it. */
export function toInput(values: ProfileValues): Omit<ProfileInput, 'version'> {
  return {
    contactName: values.contactName.trim(),
    phone: compactPhone(values.phone),
    taxNumber: values.taxNumber.trim() || undefined,
    address: toAddress(values.address),
  };
}
