import { required } from '../address/address';
import type { StaffRole } from './types';

const USERNAME = /^[a-z0-9._-]{3,255}$/;
const EMAIL = /^[^\s@]+@[^\s@]+$/;

/** The field rules of UC-WAREHOUSE-010, also used for corrections (UC-WAREHOUSE-012). */
export const STAFF_FIELD_RULES = {
  firstName: required('the first name', 100),
  lastName: required('the last name', 100),
  username: (v: string) =>
    USERNAME.test(v.trim().toLowerCase())
      ? null
      : 'Use 3 to 255 letters, digits, dots, underscores or hyphens',
  email: (v: string) =>
    EMAIL.test(v.trim()) && v.trim().length <= 254 ? null : 'Enter a valid e-mail address',
  role: (v: StaffRole | null) => (v ? null : 'Select a role'),
};
