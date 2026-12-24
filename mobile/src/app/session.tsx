import { useTranslation } from 'react-i18next';
import { ActivityIndicator, ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { useCountdown } from '@/features/auth/use-countdown';
import { session, useSession } from '@/features/auth/use-session';
import { APP_NAME } from '@/shared/config/brand';
import { appEnv } from '@/shared/config/env';
import { Button, Logo, space, type, useThemeColors } from '@/shared/ui';

/**
 * Cold start: the stored session is being refreshed. When the server cannot be reached the session
 * is kept (network errors and 5xx never end it, R36-10) and retried with a growing wait; the agent
 * can retry at once or sign out.
 */
export default function SessionScreen() {
  const { t } = useTranslation();
  const colors = useThemeColors();
  const state = useSession();
  const retryAt = state.kind === 'unreachable' ? state.retryAt : null;
  const secondsLeft = useCountdown(retryAt);

  if (state.kind !== 'unreachable') {
    return (
      <SafeAreaView style={[styles.center, { backgroundColor: colors.surfacePage }]}>
        {/* Cold start: the brand mark (no other name on this screen, so it is labelled). */}
        <Logo palette="brand" size={48} label={APP_NAME} testID="session-logo" />
        <ActivityIndicator size="large" color={colors.accent} />
        <Text accessibilityLiveRegion="polite" style={[styles.body, { color: colors.textDefault }]}>
          {t('session.restoring')}
        </Text>
      </SafeAreaView>
    );
  }

  const retrying = retryAt === null || secondsLeft === 0;

  return (
    <SafeAreaView style={[styles.safeArea, { backgroundColor: colors.surfacePage }]}>
      {/* Scrolls at large font scales (Android font size up to 200 %). */}
      <ScrollView contentContainerStyle={styles.content}>
        <Logo palette="brand" size={32} label={APP_NAME} />
        <View style={styles.heading}>
          <Text accessibilityRole="header" style={[styles.title, { color: colors.textStrong }]}>
            {t('session.unreachableTitle')}
          </Text>
          <Text style={[styles.body, { color: colors.textDefault }]}>
            {t('session.unreachableDescription')}
          </Text>
          {appEnv.variant === 'development' ? (
            <Text style={[styles.caption, { color: colors.textMuted }]}>
              {t('connection.networkDevHint')}
            </Text>
          ) : null}
        </View>

        {/* Announce the attempts, not every tick of the wait. */}
        <View accessibilityLiveRegion={retrying ? 'polite' : 'none'} style={styles.status}>
          {retrying ? <ActivityIndicator size="small" color={colors.accent} /> : null}
          <Text style={[styles.body, styles.statusText, { color: colors.textStrong }]}>
            {retrying ? t('session.retrying') : t('session.nextAttempt', { count: secondsLeft })}
          </Text>
        </View>

        <View style={styles.actions}>
          <Button
            testID="session-retry"
            label={t('session.retryNow')}
            block
            busy={retrying}
            onPress={() => session.retryNow()}
          />
          <Button
            testID="session-sign-out"
            label={t('session.signOut')}
            variant="text"
            block
            onPress={() => void session.signOut()}
          />
        </View>
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
  },
  center: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    gap: space[4],
    padding: space[6],
  },
  content: {
    flexGrow: 1,
    padding: space[6],
    gap: space[6],
    justifyContent: 'center',
    width: '100%',
    maxWidth: 480,
    alignSelf: 'center',
  },
  heading: {
    gap: space[2],
  },
  title: {
    ...type.display,
  },
  body: {
    ...type.body,
  },
  caption: {
    ...type.caption,
  },
  status: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    minHeight: 24,
  },
  statusText: {
    flexShrink: 1,
  },
  actions: {
    gap: space[2],
  },
});
