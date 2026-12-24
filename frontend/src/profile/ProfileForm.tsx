import { Alert, Button, Fieldset, Group, SimpleGrid, Stack, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useCallback, useEffect, useRef, useState } from 'react';
import { AddressFields } from '../address/AddressFields';
import { applyProblemToForm } from '../api/problemForm';
import { codeOf, isUnconfirmed } from '../inbound/outcome';
import { UnsavedChangesGuard } from '../inbound/UnsavedChangesGuard';
import type { Profile, ProfileInput } from './api';
import { FIELDS, toInput, toValues, validation, type ProfileValues } from './formValues';

/** Does not blame someone else: it may be the seller's own earlier save or a background update. */
const CHANGED_MESSAGE =
  'Your profile was changed in the meantime, possibly by an earlier attempt of yours or by an automatic update. Reload it and check it.';

interface ProfileFormProps {
  /** The stored profile; its `version` goes with the next save. */
  profile: Profile;
  /** Rejects with the API error; the form shows it. */
  onSubmit: (input: ProfileInput) => Promise<Profile>;
  /** Called after a successful save, also when the form has been left in the meantime. */
  onSaved: (saved: Profile) => void;
  /** Throws away what is typed and loads the stored profile. */
  onReload: () => Promise<void>;
}

/** UC-SELLER-008 */
export function ProfileForm({ profile, onSubmit, onSaved, onReload }: ProfileFormProps) {
  const [formErrors, setFormErrors] = useState<string[]>([]);
  const [conflict, setConflict] = useState(false);
  const [unconfirmed, setUnconfirmed] = useState(false);
  const [saving, setSaving] = useState(false);
  const [reloading, setReloading] = useState(false);
  const form = useForm({ initialValues: toValues(profile), validate: validation });
  // what is stored, to tell typed changes apart
  const stored = useRef(JSON.stringify(toInput(toValues(profile))));
  // the loading state of the button alone does not stop a second submit
  const inFlight = useRef(false);
  const { getValues } = form;
  const hasChanges = useCallback(
    () => JSON.stringify(toInput(getValues())) !== stored.current,
    [getValues],
  );

  // Disabling the fields during a save takes the focus away; give it back.
  const focused = useRef<HTMLElement>(null);
  useEffect(() => {
    if (saving || !focused.current) return;
    if (document.activeElement === document.body) focused.current.focus();
    focused.current = null;
  }, [saving]);

  const save = async (values: ProfileValues) => {
    if (inFlight.current) return;
    inFlight.current = true;
    setSaving(true);
    setFormErrors([]);
    focused.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    try {
      const saved = await onSubmit({ ...toInput(values), version: profile.version });
      stored.current = JSON.stringify(toInput(toValues(saved)));
      form.setValues(toValues(saved));
      onSaved(saved);
    } catch (error) {
      const code = codeOf(error);
      setConflict(code === 'CONCURRENT_MODIFICATION');
      setUnconfirmed(isUnconfirmed(error));
      const messages = applyProblemToForm(form, error, FIELDS);
      setFormErrors(code === 'CONCURRENT_MODIFICATION' ? [CHANGED_MESSAGE] : messages);
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  const reload = async () => {
    setReloading(true);
    try {
      await onReload();
    } finally {
      setReloading(false);
    }
  };

  return (
    <form noValidate onSubmit={(event) => form.onSubmit(save)(event)}>
      <UnsavedChangesGuard
        hasChanges={hasChanges}
        saving={saving}
        subject="your profile"
        leaveWhenSaved
      />
      <Stack maw={720}>
        {formErrors.length > 0 && (
          <Alert
            color="red"
            role="alert"
            title={
              unconfirmed
                ? 'We could not confirm that your profile was saved'
                : 'Your profile was not saved'
            }
          >
            <Stack gap="xs" align="flex-start">
              {formErrors.map((message) => (
                <span key={message}>{message}</span>
              ))}
              {unconfirmed && <span>Reload your profile to see what is stored.</span>}
              {(conflict || unconfirmed) && (
                <Button variant="default" loading={reloading} onClick={() => void reload()}>
                  Discard my changes and reload
                </Button>
              )}
            </Stack>
          </Alert>
        )}

        <TextInput
          label="Company name"
          description="Only an administrator can change it."
          value={profile.companyName}
          readOnly
          variant="filled"
        />

        {/* what is typed during a save would be replaced by the answer */}
        <Fieldset variant="unstyled" disabled={saving} miw={0}>
          <Stack>
            <SimpleGrid cols={{ base: 1, sm: 2 }}>
              <TextInput
                label="Contact person"
                withAsterisk
                {...form.getInputProps('contactName')}
              />
              <TextInput
                label="Phone"
                type="tel"
                placeholder="+905551234567"
                withAsterisk
                {...form.getInputProps('phone')}
              />
            </SimpleGrid>
            <TextInput label="Tax number" {...form.getInputProps('taxNumber')} />
            <AddressFields inputProps={form.getInputProps} />
          </Stack>
        </Fieldset>

        <Group>
          <Button type="submit" loading={saving} disabled={reloading}>
            Save changes
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
