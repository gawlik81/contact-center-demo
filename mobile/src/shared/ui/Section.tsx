import type { ReactNode } from 'react';
import { StyleSheet, Text, View } from 'react-native';

import { radius, space, type, useThemeColors } from './theme';

export interface SectionProps {
  title: string;
  children: ReactNode;
  testID?: string;
}

/** A titled group on a raised surface, separated by tone and a 1 dp line, no shadow (DESIGN.md). */
export function Section({ title, children, testID }: SectionProps) {
  const colors = useThemeColors();
  return (
    <View
      testID={testID}
      style={[
        styles.section,
        { backgroundColor: colors.surfaceRaised, borderColor: colors.borderSubtle },
      ]}
    >
      <Text accessibilityRole="header" style={[styles.title, { color: colors.textStrong }]}>
        {title}
      </Text>
      {children}
    </View>
  );
}

const styles = StyleSheet.create({
  section: {
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: radius.lg,
    padding: space[4],
    gap: space[3],
  },
  title: {
    ...type.heading,
  },
});
