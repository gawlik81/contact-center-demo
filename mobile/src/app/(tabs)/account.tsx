import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ActivityIndicator, ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { useDisplayName } from '@/features/account/use-profile';
import { session, useSession } from '@/features/auth/use-session';
import { useServerCheck } from '@/features/connection/use-server-check';
import { apiClient } from '@/services/api/client';
import { appEnv, appVersion } from '@/shared/config/env';
import { messageText } from '@/shared/i18n/api-error-message';
import {
  Button,
  LanguagePicker,
  Section,
  radius,
  space,
  type,
  useThemeColors,
  type ThemeColors,
} from '@/shared/ui';

/**
 * Account tab of a signed-in agent (MOB-006, a tab since MOB-007): who is signed in and where, the
 * server check, the language and signing out.
 */
export default function AccountScreen() {
  const { t } = useTranslation();
  const colors = useThemeColors();
  const state = useSession();
  const user = state.kind === 'signedIn' ? state.user : null;
  const displayName = useDisplayName(session.client, user?.userId ?? '');
  const [signingOut, setSigningOut] = useState(false);
  const { status, retry } = useServerCheck(apiClient);
  const checking = status.state === 'checking';
  const failed = status.state === 'failed';

  return (
    // The tab header covers the top inset and the tab bar the bottom one.
    <SafeAreaView edges={['left', 'right']} style={styles.safeArea}>
      <ScrollView contentContainerStyle={styles.content}>
        <View style={styles.intro}>
          <Text style={[styles.subtitle, { color: colors.textDefault }]}>{t('app.subtitle')}</Text>
          {appEnv.variant !== 'production' ? (
            <VariantBadge
              label={t(
                appEnv.variant === 'development' ? 'variant.development' : 'variant.staging',
              )}
              colors={colors}
            />
          ) : null}
        </View>

        <Section title={t('home.accountHeading')} testID="account-section">
          {displayName ? (
            <Field label={t('home.name')} value={displayName} colors={colors} />
          ) : null}
          <Field label={t('home.email')} value={user?.email ?? ''} colors={colors} />
          {user?.tenantName ? (
            <Field label={t('home.organization')} value={user.tenantName} colors={colors} />
          ) : null}
          <Button
            testID="sign-out"
            label={t('home.signOut')}
            variant="tonal"
            busy={signingOut}
            onPress={() => {
              setSigningOut(true);
              void session.signOut();
            }}
          />
        </Section>

        <Section title={t('home.serverHeading')} testID="server-section">
          <View style={styles.field}>
            <Text style={[styles.caption, { color: colors.textMuted }]}>
              {t('home.serverAddress')}
            </Text>
            <Text selectable style={[styles.body, { color: colors.textStrong }]}>
              {appEnv.apiBaseUrl}
            </Text>
          </View>

          <View
            testID="connection-status"
            accessibilityLiveRegion="polite"
            style={styles.statusRow}
          >
            {checking ? (
              <ActivityIndicator size="small" color={colors.accent} />
            ) : (
              <View
                importantForAccessibility="no"
                style={[styles.dot, { backgroundColor: failed ? colors.danger : colors.connected }]}
              />
            )}
            <Text
              style={[
                styles.body,
                styles.statusText,
                { color: failed ? colors.dangerText : colors.textStrong },
              ]}
            >
              {status.state === 'checking'
                ? t('connection.checking')
                : status.state === 'ok'
                  ? t('connection.ok')
                  : messageText(t, status.message)}
            </Text>
          </View>

          {failed && status.unreachable && appEnv.variant === 'development' ? (
            <Text style={[styles.caption, { color: colors.textMuted }]}>
              {t('connection.networkDevHint')}
            </Text>
          ) : null}

          <Button
            testID="connection-retry"
            label={t('connection.retry')}
            variant={failed ? 'filled' : 'tonal'}
            busy={checking}
            onPress={retry}
          />
        </Section>

        <Section title={t('home.languageHeading')}>
          <LanguagePicker label={t('home.languageHeading')} />
        </Section>

        <Text style={[styles.caption, styles.version, { color: colors.textMuted }]}>
          {t('app.version', { version: appVersion })}
        </Text>
      </ScrollView>
    </SafeAreaView>
  );
}

function Field({ label, value, colors }: { label: string; value: string; colors: ThemeColors }) {
  return (
    <View style={styles.field}>
      <Text style={[styles.caption, { color: colors.textMuted }]}>{label}</Text>
      <Text selectable style={[styles.body, { color: colors.textStrong }]}>
        {value}
      </Text>
    </View>
  );
}

function VariantBadge({ label, colors }: { label: string; colors: ThemeColors }) {
  return (
    <View style={[styles.badge, { backgroundColor: colors.warningSoft }]}>
      <Text style={[styles.badgeText, { color: colors.warningText }]}>{label}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
  },
  content: {
    padding: space[4],
    gap: space[4],
  },
  intro: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    alignItems: 'center',
    gap: space[2],
  },
  subtitle: {
    ...type.body,
    flexShrink: 1,
  },
  field: {
    gap: space[1],
  },
  statusRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    minHeight: 24,
  },
  statusText: {
    flex: 1,
  },
  dot: {
    width: 10,
    height: 10,
    borderRadius: radius.full,
  },
  body: {
    ...type.body,
  },
  caption: {
    ...type.caption,
  },
  version: {
    textAlign: 'center',
  },
  badge: {
    borderRadius: radius.sm,
    paddingHorizontal: space[2],
    paddingVertical: 2,
  },
  badgeText: {
    ...type.badge,
  },
});
