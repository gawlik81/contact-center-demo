import { fonts, type ThemeColors } from './theme';

/**
 * Header look shared by every navigator (root Stack, tab headers, the stacks inside tabs): the
 * raised surface, the strong text tint and a semibold Geist title, flat (no shadow), so a native
 * stack header and a tab header look the same.
 */
export function headerOptions(colors: ThemeColors) {
  return {
    headerStyle: { backgroundColor: colors.surfaceRaised },
    headerTintColor: colors.textStrong,
    headerTitleStyle: { fontFamily: fonts.ui, fontWeight: '600' as const },
    headerShadowVisible: false,
  };
}
