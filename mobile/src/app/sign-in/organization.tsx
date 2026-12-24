import { Redirect, useRouter } from 'expo-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';

import { updateSignInDraft, useSignInDraft } from '@/features/auth/sign-in-draft';
import { Button, ChoiceList, FormScreen, Notice } from '@/shared/ui';

/** Step 2 (only when the e-mail is in several organizations): which one to sign in to. */
export default function SignInOrganizationScreen() {
  const { t } = useTranslation();
  const router = useRouter();
  const draft = useSignInDraft();
  const [selected, setSelected] = useState<string | null>(draft.tenantId);
  const [missing, setMissing] = useState(false);

  // Opened without the e-mail step (restart of the JS bundle, deep link): start over.
  if (draft.email === '' || draft.tenants.length < 2) return <Redirect href="/sign-in" />;

  const next = () => {
    if (!selected) return setMissing(true);
    updateSignInDraft({ tenantId: selected });
    router.push('/sign-in/password');
  };

  return (
    <FormScreen
      testID="sign-in-organization"
      title={t('auth.organization.title')}
      description={t('auth.organization.description')}
    >
      {missing ? (
        <Notice tone="danger" announcement={t('auth.organization.required')}>
          {t('auth.organization.required')}
        </Notice>
      ) : null}
      <ChoiceList
        testID="sign-in-organizations"
        label={t('auth.organization.label')}
        choices={draft.tenants.map((tenant) => ({ id: tenant.id, label: tenant.name }))}
        selectedId={selected}
        onSelect={(id) => {
          setSelected(id);
          setMissing(false);
        }}
      />
      <Button
        testID="sign-in-organization-next"
        label={t('auth.organization.next')}
        block
        onPress={next}
      />
      <Button label={t('auth.back')} variant="text" block onPress={() => router.back()} />
    </FormScreen>
  );
}
