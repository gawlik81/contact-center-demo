import { useRouter } from 'expo-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { StyleSheet, Text } from 'react-native';

import { emailLookupFailure } from '@/features/auth/auth-failure';
import { EMAIL_MAX_LENGTH, isEmailLike, normalizeEmail } from '@/features/auth/email';
import { FailureNotice } from '@/features/auth/FailureNotice';
import { getSignInDraft, updateSignInDraft } from '@/features/auth/sign-in-draft';
import { SignedOutNotice } from '@/features/auth/SignedOutNotice';
import { useAuthAction } from '@/features/auth/use-auth-action';
import { useSession } from '@/features/auth/use-session';
import { findTenantsByEmail } from '@/services/auth/auth-api';
import { apiClient } from '@/services/api/client';
import { appVersion } from '@/shared/config/env';
import {
  Button,
  FormScreen,
  LanguagePicker,
  Notice,
  TextField,
  type,
  useThemeColors,
} from '@/shared/ui';

/**
 * Step 1: the work e-mail. `tenants-by-email` finds the organizations; one is taken as is, several
 * go to the choice. An empty list still goes on to the password (the server does not say whether
 * the e-mail exists, and neither does the app). A platform SUPER_ADMIN account is stopped here, so
 * is a single organization with the mobile app turned off (MOB-010, before the password). A 429
 * shows the wait and keeps the button locked until it ends (no retry by itself).
 */
export default function SignInEmailScreen() {
  const { t } = useTranslation();
  const router = useRouter();
  const colors = useThemeColors();
  const state = useSession();
  const [email, setEmail] = useState(() => getSignInDraft().email);
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [roleBlocked, setRoleBlocked] = useState(false);
  const [appDisabled, setAppDisabled] = useState(false);
  const { busy, failure, locked, secondsLeft, run } = useAuthAction();
  const notice = state.kind === 'signedOut' && !roleBlocked && !appDisabled ? state.notice : null;

  const submit = () => {
    const value = normalizeEmail(email);
    if (value === '') return setFieldError(t('auth.email.required'));
    if (!isEmailLike(value)) return setFieldError(t('auth.email.invalid'));
    setFieldError(null);
    setRoleBlocked(false);
    setAppDisabled(false);
    void run(
      async () => {
        const { tenants, superAdminAccount } = await findTenantsByEmail(apiClient, value);
        if (superAdminAccount) {
          setRoleBlocked(true);
          return;
        }
        const list = Array.isArray(tenants) ? tenants : [];
        if (list.length === 1 && list[0]?.mobileAppEnabled === false) {
          setAppDisabled(true);
          return;
        }
        updateSignInDraft({
          email: value,
          tenants: list,
          tenantId: list.length === 1 ? (list[0]?.id ?? null) : null,
        });
        router.push(list.length > 1 ? '/sign-in/organization' : '/sign-in/password');
      },
      (error) => emailLookupFailure(error, Date.now()),
    );
  };

  return (
    <FormScreen
      testID="sign-in-email"
      title={t('auth.email.title')}
      description={t('auth.email.description')}
      footer={
        <>
          <LanguagePicker label={t('home.languageHeading')} />
          <Text style={[styles.version, { color: colors.textMuted }]}>
            {t('app.version', { version: appVersion })}
          </Text>
        </>
      }
    >
      <SignedOutNotice reason={roleBlocked ? 'roleNotAllowed' : notice} />
      {appDisabled ? (
        <Notice
          tone="warning"
          testID="sign-in-app-disabled"
          announcement={t('auth.organization.appDisabled')}
        >
          {t('auth.organization.appDisabled')}
        </Notice>
      ) : null}
      <FailureNotice failure={failure} secondsLeft={secondsLeft} />
      <TextField
        testID="sign-in-email-input"
        label={t('auth.email.label')}
        value={email}
        onChangeText={(value) => {
          setEmail(value);
          if (fieldError) setFieldError(null);
          if (appDisabled) setAppDisabled(false);
        }}
        error={fieldError}
        autoCapitalize="none"
        autoCorrect={false}
        autoComplete="email"
        textContentType="emailAddress"
        importantForAutofill="yes"
        keyboardType="email-address"
        inputMode="email"
        maxLength={EMAIL_MAX_LENGTH}
        returnKeyType="next"
        enterKeyHint="next"
        submitBehavior="submit"
        onSubmitEditing={submit}
      />
      <Button
        testID="sign-in-email-next"
        label={t('auth.email.next')}
        block
        busy={busy}
        disabled={locked}
        onPress={submit}
      />
    </FormScreen>
  );
}

const styles = StyleSheet.create({
  version: {
    ...type.caption,
  },
});
