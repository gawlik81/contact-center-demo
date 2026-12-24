import { Redirect, useRouter } from 'expo-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { StyleSheet, Text, View } from 'react-native';

import { signInFailure } from '@/features/auth/auth-failure';
import { FailureNotice } from '@/features/auth/FailureNotice';
import { useSignInDraft } from '@/features/auth/sign-in-draft';
import { SignedOutNotice } from '@/features/auth/SignedOutNotice';
import { useAuthAction } from '@/features/auth/use-auth-action';
import { session } from '@/features/auth/use-session';
import { PASSWORD_MAX_LENGTH, PASSWORD_MIN_LENGTH } from '@/features/auth/password-rules';
import { Button, FormScreen, TextField, radius, space, type, useThemeColors } from '@/shared/ui';

/**
 * Step 3: the password. A 401 is "wrong e-mail or password", never "session expired"; 429 shows
 * the wait (the limiter may count other agents behind the same mobile network address).
 * Success moves on by itself: the session state picks the next screen.
 */
export default function SignInPasswordScreen() {
  const { t } = useTranslation();
  const router = useRouter();
  const colors = useThemeColors();
  const draft = useSignInDraft();
  const [password, setPassword] = useState('');
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [roleBlocked, setRoleBlocked] = useState(false);
  const { busy, failure, locked, secondsLeft, run } = useAuthAction();

  if (draft.email === '') return <Redirect href="/sign-in" />;
  const tenantName = draft.tenants.find((tenant) => tenant.id === draft.tenantId)?.name ?? null;

  const submit = () => {
    if (password === '') return setFieldError(t('auth.password.required'));
    if (password.length < PASSWORD_MIN_LENGTH) return setFieldError(t('auth.password.tooShort'));
    setFieldError(null);
    setRoleBlocked(false);
    void run(
      async () => {
        const step = await session.signIn({
          tenantId: draft.tenantId ?? '',
          email: draft.email,
          password,
        });
        if (step === 'roleNotAllowed') {
          setPassword('');
          setRoleBlocked(true);
        }
      },
      (error) => signInFailure(error, Date.now()),
    );
  };

  return (
    <FormScreen testID="sign-in-password" title={t('auth.password.title')}>
      <View
        style={[
          styles.account,
          { backgroundColor: colors.surfaceRaised, borderColor: colors.borderSubtle },
        ]}
      >
        <View style={styles.accountText}>
          <Text style={[styles.caption, { color: colors.textMuted }]}>
            {t('auth.password.account')}
          </Text>
          <Text style={[styles.body, { color: colors.textStrong }]}>{draft.email}</Text>
          {tenantName ? (
            <>
              <Text style={[styles.caption, styles.spaced, { color: colors.textMuted }]}>
                {t('auth.password.organization')}
              </Text>
              <Text style={[styles.body, { color: colors.textStrong }]}>{tenantName}</Text>
            </>
          ) : null}
        </View>
        <Button
          testID="sign-in-change-account"
          label={t('auth.password.change')}
          variant="text"
          disabled={busy}
          onPress={() => router.dismissTo('/sign-in')}
        />
      </View>

      <SignedOutNotice reason={roleBlocked ? 'roleNotAllowed' : null} />
      <FailureNotice failure={failure} secondsLeft={secondsLeft} />

      <TextField
        testID="sign-in-password-input"
        label={t('auth.password.label')}
        value={password}
        onChangeText={(value) => {
          setPassword(value);
          if (fieldError) setFieldError(null);
        }}
        error={fieldError}
        secret={{ show: t('auth.secretShow'), hide: t('auth.secretHide') }}
        autoCapitalize="none"
        autoCorrect={false}
        autoComplete="current-password"
        textContentType="password"
        importantForAutofill="yes"
        maxLength={PASSWORD_MAX_LENGTH}
        autoFocus
        returnKeyType="go"
        enterKeyHint="go"
        submitBehavior="submit"
        onSubmitEditing={submit}
      />
      <Button
        testID="sign-in-submit"
        label={t('auth.password.submit')}
        block
        busy={busy}
        disabled={locked}
        onPress={submit}
      />
    </FormScreen>
  );
}

const styles = StyleSheet.create({
  account: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[2],
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: radius.md,
    paddingVertical: space[3],
    paddingLeft: space[4],
    paddingRight: space[1],
  },
  accountText: {
    flex: 1,
    gap: 2,
  },
  spaced: {
    marginTop: space[2],
  },
  caption: {
    ...type.caption,
  },
  body: {
    ...type.body,
  },
});
