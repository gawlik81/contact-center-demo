import { StyleSheet, View } from 'react-native';

import { radius, space, touchTarget, useThemeColors } from '@/shared/ui';

export interface ListSkeletonProps {
  /** Read out instead of the shapes (e.g. "Szukam…"). */
  label: string;
  rows?: number;
  /** `false` when a live region of the screen already announces the loading. */
  announce?: boolean;
  testID?: string;
}

/**
 * Still placeholder rows in the shape of the list that is loading (no shimmer: the system answers
 * with tone, not motion). TalkBack hears only `label`, announced as it appears (unless `announce`
 * is off).
 */
export function ListSkeleton({ label, rows = 4, announce = true, testID }: ListSkeletonProps) {
  const colors = useThemeColors();
  return (
    <View
      testID={testID}
      accessible
      accessibilityLabel={label}
      accessibilityRole="progressbar"
      accessibilityState={{ busy: true }}
      accessibilityLiveRegion={announce ? 'polite' : 'none'}
    >
      {Array.from({ length: rows }, (_, index) => (
        <View key={index} style={[styles.row, { borderBottomColor: colors.borderSubtle }]}>
          <View
            style={[
              styles.bar,
              styles.title,
              // Each row a little different, so it reads as a list and not as a stripe pattern.
              { backgroundColor: colors.surfaceMuted, width: `${70 - ((index * 13) % 30)}%` },
            ]}
          />
          <View style={[styles.bar, styles.line, { backgroundColor: colors.surfaceMuted }]} />
        </View>
      ))}
    </View>
  );
}

const styles = StyleSheet.create({
  row: {
    minHeight: touchTarget + space[4],
    justifyContent: 'center',
    gap: space[2],
    paddingHorizontal: space[4],
    paddingVertical: space[3],
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  bar: {
    borderRadius: radius.sm,
  },
  title: {
    height: 16,
  },
  line: {
    height: 12,
    width: '45%',
  },
});
