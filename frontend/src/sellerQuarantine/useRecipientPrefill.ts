import type { UseFormReturnType } from '@mantine/form';
import { useEffect, type RefObject } from 'react';
import { toAddressValues } from '../address/address';
import { useOwnApplication } from '../applicant/api';
import { useProfile } from '../profile/api';
import type { DecisionValues, RecipientValues } from './recipientValues';

export interface Prefill {
  /** What the form holds without anything typed: empty, then what was filled in. */
  baseline: RecipientValues;
  profileDone: boolean;
  emailDone: boolean;
}

const emptyAddress = (address: RecipientValues['address']) =>
  Object.values(address).every((v) => !v);

/**
 * Fills the recipient from the seller profile and the applicant's e-mail (UC-INVENTORY-006 step 1).
 * Each source is applied once, and never over something that was typed.
 */
export function useRecipientPrefill(
  form: UseFormReturnType<DecisionValues>,
  prefillRef: RefObject<Prefill>,
) {
  const profile = useProfile();
  const application = useOwnApplication();
  const { getValues, setFieldValue } = form;

  useEffect(() => {
    const data = profile.data;
    const prefill = prefillRef.current;
    if (!data || prefill.profileDone) return;
    prefill.profileDone = true;
    const typed = getValues().returnRecipient;
    if (!typed.name) {
      prefill.baseline.name = data.contactName;
      setFieldValue('returnRecipient.name', data.contactName);
    }
    if (!typed.phone) {
      prefill.baseline.phone = data.phone;
      setFieldValue('returnRecipient.phone', data.phone);
    }
    // as a whole: half a typed address must not be completed with another one
    if (emptyAddress(typed.address)) {
      prefill.baseline.address = toAddressValues(data.address);
      setFieldValue('returnRecipient.address', toAddressValues(data.address));
    }
  }, [profile.data, prefillRef, getValues, setFieldValue]);

  useEffect(() => {
    const email = application.data?.applicantEmail;
    const prefill = prefillRef.current;
    if (!email || prefill.emailDone) return;
    prefill.emailDone = true;
    if (!getValues().returnRecipient.email) {
      prefill.baseline.email = email;
      setFieldValue('returnRecipient.email', email);
    }
  }, [application.data, prefillRef, getValues, setFieldValue]);

  return { profile, application };
}
