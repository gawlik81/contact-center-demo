import { useEffect, type ReactNode } from 'react';
import { AccessibilityInfo, StyleSheet, Text, View } from 'react-native';

import { radius, space, type, useThemeColors } from './theme';

export interface NoticeProps {
  /** `danger`: the last action failed; `warning`: something the agent must know; `neutral`: info. */
  tone: 'danger' | 'warning' | 'neutral';
  children: ReactNode;
  /** Extra content under the text (e.g. a countdown). */
  footer?: ReactNode;
  /**
   * Read out by TalkBack whenever it changes (e.g. the error after a submit). A live region that
   * mounts together with its text is often not announced, so errors are announced explicitly.
   */
  announcement?: string | null;
  testID?: string;
}

/**
 * Inline message on a soft surface with text of the same hue (DESIGN.md states: soft background,
 * darker text, no loud fill). Announced politely; `danger` interrupts as an alert.
 */
export function Notice({ tone, children, footer, announcement = null, testID }: NoticeProps) {
  const colors = useThemeColors();
  useEffect(() => {
    if (announcement) AccessibilityInfo.announceForAccessibility(announcement);
  }, [announcement]);
  const palette = {
    danger: { background: colors.dangerSoft, text: colors.dangerText },
    warning: { background: colors.warningSoft, text: colors.warningText },
    neutral: { background: colors.neutralSoft, text: colors.textStrong },
  }[tone];

  return (
    <View
      testID={testID}
      accessibilityRole={tone === 'danger' ? 'alert' : undefined}
      accessibilityLiveRegion={tone === 'danger' ? 'assertive' : 'polite'}
      style={[styles.notice, { backgroundColor: palette.background }]}
    >
      <Text style={[styles.text, { color: palette.text }]}>{children}</Text>
      {footer}
    </View>
  );
}

const styles = StyleSheet.create({
  notice: {
    borderRadius: radius.md,
    paddingHorizontal: space[4],
    paddingVertical: space[3],
    gap: space[1],
  },
  text: {
    ...type.body,
  },
});
