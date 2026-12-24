import type { ReactNode } from 'react';
import { KeyboardAvoidingView, ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { APP_NAME } from '@/shared/config/brand';
import { appEnv } from '@/shared/config/env';
import { useTranslation } from 'react-i18next';

import { Logo } from './Logo';
import { radius, space, type, useThemeColors } from './theme';

export interface FormScreenProps {
  title: string;
  description?: ReactNode;
  children: ReactNode;
  /** Under the form, separated: language choice, version. */
  footer?: ReactNode;
  testID?: string;
}

/**
 * Scaffold of the sign-in screens: logo mark and product name, one step title, the form, then a
 * quiet footer.
 * Edge-to-edge (Android 15+ always): insets from SafeAreaView; the keyboard pushes the content up
 * (`padding`, since adjustResize no longer resizes an edge-to-edge window) and taps reach the
 * buttons while it is open.
 */
export function FormScreen({ title, description, children, footer, testID }: FormScreenProps) {
  const colors = useThemeColors();
  const { t } = useTranslation();

  return (
    <SafeAreaView
      style={[styles.safeArea, { backgroundColor: colors.surfacePage }]}
      testID={testID}
    >
      <KeyboardAvoidingView behavior="padding" style={styles.flex}>
        <ScrollView
          contentContainerStyle={styles.content}
          keyboardShouldPersistTaps="handled"
          keyboardDismissMode="on-drag"
        >
          <View style={styles.brandRow}>
            {/* Brand palette on the sign-in screens; the name next to it is what TalkBack reads. */}
            <Logo palette="brand" size={24} label={null} testID="brand-logo" />
            <Text style={[styles.brand, { color: colors.textStrong }]}>{APP_NAME}</Text>
            {appEnv.variant !== 'production' ? (
              <View style={[styles.badge, { backgroundColor: colors.warningSoft }]}>
                <Text style={[styles.badgeText, { color: colors.warningText }]}>
                  {t(appEnv.variant === 'development' ? 'variant.development' : 'variant.staging')}
                </Text>
              </View>
            ) : null}
          </View>

          <View style={styles.heading}>
            <Text accessibilityRole="header" style={[styles.title, { color: colors.textStrong }]}>
              {title}
            </Text>
            {typeof description === 'string' ? (
              <Text style={[styles.description, { color: colors.textDefault }]}>{description}</Text>
            ) : (
              description
            )}
          </View>

          <View style={styles.form}>{children}</View>

          {footer ? (
            <View style={[styles.footer, { borderTopColor: colors.borderSubtle }]}>{footer}</View>
          ) : null}
        </ScrollView>
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
  },
  flex: {
    flex: 1,
  },
  content: {
    flexGrow: 1,
    paddingHorizontal: space[6],
    paddingTop: space[6],
    paddingBottom: space[8],
    gap: space[6],
    // A readable column on wide phones and tablets in portrait.
    width: '100%',
    maxWidth: 480,
    alignSelf: 'center',
  },
  brandRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    alignItems: 'center',
    gap: space[3],
    minHeight: 32,
  },
  brand: {
    ...type.heading,
  },
  badge: {
    borderRadius: radius.sm,
    paddingHorizontal: space[2],
    paddingVertical: 2,
  },
  badgeText: {
    ...type.badge,
  },
  heading: {
    gap: space[2],
    marginTop: space[4],
  },
  title: {
    ...type.display,
  },
  description: {
    ...type.body,
  },
  form: {
    gap: space[4],
  },
  footer: {
    marginTop: 'auto',
    paddingTop: space[4],
    borderTopWidth: StyleSheet.hairlineWidth,
    gap: space[3],
  },
});
