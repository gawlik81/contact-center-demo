import { Tabs } from 'expo-router/js-tabs';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { StyleSheet, Text, View, useWindowDimensions } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useAcw } from '@/features/disposition/use-acw';
import {
  NavIcon,
  headerOptions,
  radius,
  space,
  type,
  useThemeColors,
  type NavIconName,
  type ThemeColors,
} from '@/shared/ui';

/** Labels grow with the system font size up to this factor; the bar grows with them. */
const MAX_LABEL_SCALE = 1.5;
/** Material 3 navigation bar: 12 dp top, 32 dp active indicator, 4 dp gap, label, 16 dp bottom. */
const INDICATOR = { width: 64, height: 32 } as const;
const BAR_PADDING_TOP = 12;
const BAR_PADDING_BOTTOM = 16;
const LABEL_GAP = 4;
const LABEL_LINE_HEIGHT = 16;
/** The tab button's own padding (react-navigation bottom tab item). */
const ITEM_PADDING = 5;

/**
 * Signed-in navigation (MOB-007, owner decision 2026-12-25): bottom tabs Status, Customers and
 * Account. Status (`index`, the `/` route) is the first tab, so a cold start and the not-found
 * screen's "home" land there. JS tabs from expo-router (no extra native module: react-native-screens
 * only, already used by the native Stack). Switching tabs is a cut, not a slide (DESIGN.md: tone,
 * not motion); Back on another tab returns to Status, then leaves the app.
 */
export default function TabsLayout() {
  const { t } = useTranslation();
  const colors = useThemeColors();
  const insets = useSafeAreaInsets();
  const { fontScale } = useWindowDimensions();
  // After-contact work waiting (MOB-009): a count on the Status tab, visible from every tab. A
  // contact that went away (only an unsaved note to read) waits for nothing, so it is not counted.
  const pendingAcw = useAcw().entries.filter((e) => !e.gone).length;
  const labelLineHeight = Math.ceil(LABEL_LINE_HEIGHT * Math.min(fontScale, MAX_LABEL_SCALE));
  const barHeight =
    BAR_PADDING_TOP +
    INDICATOR.height +
    LABEL_GAP +
    labelLineHeight +
    BAR_PADDING_BOTTOM +
    insets.bottom;

  const tab = (name: NavIconName, label: string) => ({
    title: label,
    tabBarAccessibilityLabel: label,
    tabBarButtonTestID: `tab-${name}`,
    tabBarIcon: ({ focused }: { focused: boolean }) => (
      <TabIndicator focused={focused} colors={colors}>
        <NavIcon name={name} color={focused ? colors.accent : colors.textMuted} />
      </TabIndicator>
    ),
  });

  return (
    <Tabs
      backBehavior="firstRoute"
      screenOptions={{
        ...headerOptions(colors),
        sceneStyle: { backgroundColor: colors.surfacePage },
        animation: 'none',
        tabBarActiveTintColor: colors.onAccentSoft,
        tabBarInactiveTintColor: colors.textDefault,
        tabBarStyle: {
          height: barHeight,
          backgroundColor: colors.surfaceRaised,
          borderTopColor: colors.borderSubtle,
          elevation: 0,
        },
        tabBarIconStyle: {
          width: INDICATOR.width,
          height: INDICATOR.height,
          marginTop: BAR_PADDING_TOP - ITEM_PADDING,
        },
        tabBarLabel: ({ focused, color, children }) => (
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_LABEL_SCALE}
            style={[styles.label, focused && styles.labelFocused, { color }]}
          >
            {children}
          </Text>
        ),
      }}
    >
      <Tabs.Screen
        name="index"
        options={{
          ...tab('status', t('tabs.status')),
          ...(pendingAcw > 0
            ? {
                tabBarBadge: pendingAcw,
                tabBarBadgeStyle: { backgroundColor: colors.time, color: colors.onAccent },
                tabBarAccessibilityLabel: t('tabs.statusPending', { count: pendingAcw }),
              }
            : {}),
        }}
      />
      {/* The customers tab has its own Stack (search -> customer card), with its own header. */}
      <Tabs.Screen
        name="customers"
        options={{ ...tab('customers', t('tabs.customers')), headerShown: false }}
      />
      <Tabs.Screen name="account" options={tab('account', t('tabs.account'))} />
    </Tabs>
  );
}

/** Material 3 active indicator: a soft accent pill behind the icon of the current tab. */
function TabIndicator({
  focused,
  colors,
  children,
}: {
  focused: boolean;
  colors: ThemeColors;
  children: ReactNode;
}) {
  return (
    <View style={[styles.indicator, focused && { backgroundColor: colors.accentSoft }]}>
      {children}
    </View>
  );
}

const styles = StyleSheet.create({
  indicator: {
    width: INDICATOR.width,
    height: INDICATOR.height,
    borderRadius: radius.full,
    alignItems: 'center',
    justifyContent: 'center',
  },
  label: {
    ...type.label,
    fontSize: 12,
    lineHeight: LABEL_LINE_HEIGHT,
    marginTop: LABEL_GAP,
    paddingHorizontal: space[1],
    textAlign: 'center',
  },
  labelFocused: {
    fontWeight: '600',
  },
});
