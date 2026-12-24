/** People write phone numbers with spaces, brackets and dashes; the server wants digits only. */
export function compactPhone(value: string): string {
  return value.replace(/[\s()/.-]/g, '');
}

/** E.164, as every service validates it. */
export const phoneValidation = (value: string) =>
  /^\+[1-9][0-9]{1,14}$/.test(compactPhone(value))
    ? null
    : 'Enter the number with + and the country code, e.g. +905551234567';
