import { useTranslation } from 'react-i18next';
import { StyleSheet, Text } from 'react-native';

import { messageText } from '@/shared/i18n/api-error-message';
import { Notice, type, useThemeColors } from '@/shared/ui';

import { retryInMessage, type AuthFailure } from './auth-failure';
import { formatCountdown } from './use-countdown';

/**
 * The failure of the last attempt. A 429 adds when to try again: a sentence with the wait the
 * server gave (minutes or seconds, plural forms; announced once) and a fixed-width `m:ss` timer for
 * the eye, hidden from the screen reader so it is not read every second.
 */
export function FailureNotice({
  failure,
  secondsLeft,
}: {
  failure: AuthFailure | null;
  secondsLeft: number;
}) {
  const { t } = useTranslation();
  const colors = useThemeColors();
  if (!failure || failure.kind === 'silent') return null;
  const counting = failure.kind === 'rateLimited' && failure.retryAt !== null && secondsLeft > 0;
  const wait =
    failure.kind === 'rateLimited' && failure.waitSeconds !== null
      ? ` ${messageText(t, retryInMessage(failure.waitSeconds))}`
      : '';
  const text = messageText(t, failure.message) + (counting ? wait : '');

  return (
    <Notice
      tone="danger"
      testID="auth-failure"
      // Announced once per failure (not again when the countdown ends and the wait sentence goes).
      announcement={messageText(t, failure.message) + wait}
      footer={
        counting ? (
          <Text
            testID="auth-countdown"
            importantForAccessibility="no-hide-descendants"
            style={[styles.timer, { color: colors.dangerText }]}
          >
            {formatCountdown(secondsLeft)}
          </Text>
        ) : null
      }
    >
      {text}
    </Notice>
  );
}

const styles = StyleSheet.create({
  timer: {
    ...type.value,
  },
});
