import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { StyleSheet, Text, View, type TextInputInstance } from 'react-native';

import { changePasswordFailure } from '@/features/auth/auth-failure';
import { FailureNotice } from '@/features/auth/FailureNotice';
import {
  PASSWORD_MAX_LENGTH,
  checkPasswordRules,
  meetsPasswordRules,
} from '@/features/auth/password-rules';
import { useAuthAction } from '@/features/auth/use-auth-action';
import { useCancelSignInOnBack } from '@/features/auth/use-cancel-on-back';
import { session } from '@/features/auth/use-session';
import { Button, FormScreen, TextField, radius, space, type, useThemeColors } from '@/shared/ui';

/**
 * Forced password change (pending login, BE-347): comes before the TOTP code. A 401 here is a wrong
 * current password (no refresh, no sign-out); 422 is a password the server refuses. The rules are
 * shown live, the server stays the judge. Other devices of the agent are signed out by the server.
 */
export default function ChangePasswordScreen() {
  const { t } = useTranslation();
  const colors = useThemeColors();
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<{ current?: string; next?: string; confirm?: string }>({});
  const { busy, failure, secondsLeft, run } = useAuthAction();
  const nextRef = useRef<TextInputInstance>(null);
  const confirmRef = useRef<TextInputInstance>(null);
  const rules = checkPasswordRules(next);
  useCancelSignInOnBack(!busy);

  const submit = () => {
    const found: typeof errors = {};
    if (current === '') found.current = t('auth.changePassword.currentRequired');
    if (!meetsPasswordRules(next)) found.next = t('auth.changePassword.weak');
    else if (confirm !== next) found.confirm = t('auth.changePassword.mismatch');
    setErrors(found);
    if (Object.keys(found).length > 0) return;
    void run(async () => {
      await session.changePassword(current, next);
    }, changePasswordFailure);
  };

  const rule = (met: boolean, label: string) => (
    <View
      style={styles.rule}
      accessible
      accessibilityLabel={`${label}: ${t(met ? 'auth.changePassword.ruleMet' : 'auth.changePassword.ruleNotMet')}`}
    >
      <View
        style={[
          styles.ruleMark,
          met
            ? { backgroundColor: colors.connected, borderColor: colors.connected }
            : { borderColor: colors.borderControl },
        ]}
      />
      <Text style={[styles.ruleText, { color: met ? colors.textStrong : colors.textDefault }]}>
        {label}
      </Text>
    </View>
  );

  return (
    <FormScreen
      testID="change-password"
      title={t('auth.changePassword.title')}
      description={t('auth.changePassword.description')}
    >
      <FailureNotice failure={failure} secondsLeft={secondsLeft} />
      <TextField
        testID="change-password-current"
        label={t('auth.changePassword.current')}
        value={current}
        onChangeText={setCurrent}
        error={errors.current}
        secret={{ show: t('auth.secretShow'), hide: t('auth.secretHide') }}
        autoCapitalize="none"
        autoCorrect={false}
        autoComplete="current-password"
        maxLength={PASSWORD_MAX_LENGTH}
        textContentType="password"
        returnKeyType="next"
        submitBehavior="submit"
        onSubmitEditing={() => nextRef.current?.focus()}
      />
      <TextField
        ref={nextRef}
        testID="change-password-new"
        label={t('auth.changePassword.new')}
        value={next}
        onChangeText={setNext}
        error={errors.next}
        secret={{ show: t('auth.secretShow'), hide: t('auth.secretHide') }}
        autoCapitalize="none"
        autoCorrect={false}
        autoComplete="new-password"
        maxLength={PASSWORD_MAX_LENGTH}
        textContentType="newPassword"
        returnKeyType="next"
        submitBehavior="submit"
        onSubmitEditing={() => confirmRef.current?.focus()}
        hint={
          <View style={styles.rules}>
            <Text style={[styles.rulesHeading, { color: colors.textMuted }]}>
              {t('auth.changePassword.rulesHeading')}
            </Text>
            {rule(rules.length, t('auth.changePassword.ruleLength'))}
            {rule(rules.digit, t('auth.changePassword.ruleDigit'))}
            {rule(rules.upper, t('auth.changePassword.ruleUpper'))}
          </View>
        }
      />
      <TextField
        ref={confirmRef}
        testID="change-password-confirm"
        label={t('auth.changePassword.confirm')}
        value={confirm}
        onChangeText={setConfirm}
        error={errors.confirm}
        secret={{ show: t('auth.secretShow'), hide: t('auth.secretHide') }}
        autoCapitalize="none"
        autoCorrect={false}
        autoComplete="new-password"
        maxLength={PASSWORD_MAX_LENGTH}
        textContentType="newPassword"
        returnKeyType="go"
        submitBehavior="submit"
        onSubmitEditing={submit}
      />
      <Button
        testID="change-password-submit"
        label={t('auth.changePassword.submit')}
        block
        busy={busy}
        onPress={submit}
      />
      <Button
        testID="sign-in-cancel"
        label={t('auth.cancel')}
        variant="text"
        block
        disabled={busy}
        onPress={() => void session.cancelPendingSignIn()}
      />
    </FormScreen>
  );
}

const styles = StyleSheet.create({
  rules: {
    gap: space[1],
    paddingTop: space[1],
  },
  rulesHeading: {
    ...type.caption,
  },
  rule: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[2],
  },
  ruleMark: {
    width: 10,
    height: 10,
    borderRadius: radius.full,
    borderWidth: 1.5,
  },
  ruleText: {
    ...type.caption,
  },
});
