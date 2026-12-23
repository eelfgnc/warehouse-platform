/** The address of the API (api-conventions): the same in every service. */
export interface Address {
  line1: string;
  line2?: string;
  city: string;
  postalCode?: string;
  region?: string;
  country: string;
}

export interface AddressValues {
  line1: string;
  line2: string;
  city: string;
  postalCode: string;
  region: string;
  country: string | null;
}

/** Form paths of a form that keeps the values under `address`, for `applyProblemToForm`. */
export const ADDRESS_FIELDS = [
  'address.line1',
  'address.line2',
  'address.city',
  'address.postalCode',
  'address.region',
  'address.country',
];

export const optional = (max: number) => (value: string) =>
  value.trim().length > max ? `At most ${max} characters` : null;
export const required = (label: string, max: number) => (value: string) =>
  value.trim() === '' ? `Enter ${label}` : optional(max)(value);

export const addressValidation = {
  line1: required('the street', 200),
  line2: optional(200),
  city: required('the city', 100),
  postalCode: optional(20),
  region: optional(100),
  country: (value: string | null) => (value ? null : 'Select a country'),
};

export function toAddressValues(address?: Address): AddressValues {
  return {
    line1: address?.line1 ?? '',
    line2: address?.line2 ?? '',
    city: address?.city ?? '',
    postalCode: address?.postalCode ?? '',
    region: address?.region ?? '',
    country: address?.country ?? null,
  };
}

export function toAddress(values: AddressValues): Address {
  return {
    line1: values.line1.trim(),
    line2: values.line2.trim() || undefined,
    city: values.city.trim(),
    postalCode: values.postalCode.trim() || undefined,
    region: values.region.trim() || undefined,
    country: values.country ?? '',
  };
}

export function formatAddress(address: Address): string {
  return [
    address.line1,
    address.line2,
    [address.postalCode, address.city].filter(Boolean).join(' '),
    address.region,
    address.country,
  ]
    .filter(Boolean)
    .join(', ');
}
