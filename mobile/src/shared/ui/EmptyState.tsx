import type { ReactNode } from 'react';
import { StyleSheet, Text, View } from 'react-native';

import { radius, space, type, useThemeColors } from './theme';

export interface EmptyStateProps {
  /** Decorative drawing (hidden from TalkBack), e.g. a `NavIcon` in `textMuted`. */
  icon?: ReactNode;
  /** Names what is missing. */
  title: string;
  /** Says what comes next (DESIGN.md, The Voice Rule). */
  description: string;
  /** Optional action under the text (e.g. a retry button). */
  children?: ReactNode;
  testID?: string;
}

/**
 * Centered empty state: a quiet icon on a muted disc, the missing thing as a heading and what to do
 * next. No card and no shadow: it sits on the page surface (The Flat-at-Rest Rule).
 */
export function EmptyState({ icon, title, description, children, testID }: EmptyStateProps) {
  const colors = useThemeColors();
  return (
    <View testID={testID} style={styles.container}>
      {icon ? (
        <View
          importantForAccessibility="no-hide-descendants"
          style={[styles.disc, { backgroundColor: colors.surfaceMuted }]}
        >
          {icon}
        </View>
      ) : null}
      <Text accessibilityRole="header" style={[styles.title, { color: colors.textStrong }]}>
        {title}
      </Text>
      <Text style={[styles.description, { color: colors.textDefault }]}>{description}</Text>
      {children}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    alignItems: 'center',
    alignSelf: 'center',
    maxWidth: 360,
    paddingHorizontal: space[4],
    paddingVertical: space[8],
    gap: space[3],
  },
  disc: {
    width: 64,
    height: 64,
    borderRadius: radius.full,
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: space[1],
  },
  title: {
    ...type.heading,
    textAlign: 'center',
  },
  description: {
    ...type.body,
    textAlign: 'center',
  },
});
