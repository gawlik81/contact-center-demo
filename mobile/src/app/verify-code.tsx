import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { StyleSheet } from 'react-native';

import { mfaFailure } from '@/features/auth/auth-failure';
import { FailureNotice } from '@/features/auth/FailureNotice';
import { useAuthAction } from '@/features/auth/use-auth-action';
import { useCancelSignInOnBack } from '@/features/auth/use-cancel-on-back';
import { session } from '@/features/auth/use-session';
import { Button, FormScreen, TextField, type } from '@/shared/ui';

const CODE_LENGTH = 6;

/**
 * TOTP step of an account with MFA (pending login, BE-347). Until the code is accepted nothing
 * else is called and no WebSocket is opened. Six digits send the code at once; a wrong code (401)
 * clears the field for the next one; 429 shows the wait; 409 means MFA is unusable for this
 * account (administrator). The app never turns MFA on (EPIC-36-PLAN §14 q15).
 */
export default function VerifyCodeScreen() {
  const { t } = useTranslation();
  const [code, setCode] = useState('');
  const [fieldError, setFieldError] = useState<string | null>(null);
  const { busy, failure, locked, secondsLeft, run } = useAuthAction();
  useCancelSignInOnBack(!busy);

  const submit = (value: string = code) => {
    if (value.length !== CODE_LENGTH) return setFieldError(t('auth.mfa.invalidFormat'));
    setFieldError(null);
    void run(
      async () => {
        try {
          await session.verifyMfa(value);
        } catch (error) {
          setCode('');
          throw error;
        }
      },
      (error) => mfaFailure(error, Date.now()),
    );
  };

  return (
    <FormScreen
      testID="verify-code"
      title={t('auth.mfa.title')}
      description={t('auth.mfa.description')}
    >
      <FailureNotice failure={failure} secondsLeft={secondsLeft} />
      <TextField
        testID="verify-code-input"
        label={t('auth.mfa.label')}
        value={code}
        onChangeText={(value) => {
          const digits = value.replace(/\D/g, '').slice(0, CODE_LENGTH);
          setCode(digits);
          if (fieldError) setFieldError(null);
          if (digits.length === CODE_LENGTH && !locked) submit(digits);
        }}
        error={fieldError}
        keyboardType="number-pad"
        inputMode="numeric"
        autoComplete="one-time-code"
        textContentType="oneTimeCode"
        importantForAutofill="yes"
        autoFocus
        maxLength={CODE_LENGTH}
        returnKeyType="done"
        onSubmitEditing={() => submit()}
        inputStyle={styles.code}
      />
      <Button
        testID="verify-code-submit"
        label={t('auth.mfa.submit')}
        block
        busy={busy}
        disabled={locked}
        onPress={() => submit()}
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
  code: {
    ...type.code,
  },
});
