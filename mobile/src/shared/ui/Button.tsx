import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native';

import { radius, space, touchTarget, type, useThemeColors } from './theme';

export interface ButtonProps {
  label: string;
  onPress: () => void;
  /** `filled` for the one main action of a screen, `tonal` for the others (Material 3). */
  variant?: 'filled' | 'tonal';
  disabled?: boolean;
  /** Shows a spinner and blocks presses (prevents double submission). */
  busy?: boolean;
  accessibilityHint?: string;
  testID?: string;
}

export function Button({
  label,
  onPress,
  variant = 'filled',
  disabled = false,
  busy = false,
  accessibilityHint,
  testID,
}: ButtonProps) {
  const colors = useThemeColors();
  const inactive = disabled || busy;
  const background = variant === 'filled' ? colors.accent : colors.accentSoft;
  const foreground = variant === 'filled' ? colors.onAccent : colors.onAccentSoft;

  return (
    <Pressable
      testID={testID}
      onPress={onPress}
      disabled={inactive}
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityHint={accessibilityHint}
      accessibilityState={{ disabled: inactive, busy }}
      android_ripple={{ color: foreground, foreground: true }}
      style={[styles.button, { backgroundColor: inactive ? colors.surfaceMuted : background }]}
    >
      <View style={styles.content}>
        {busy ? <ActivityIndicator size="small" color={colors.textMuted} /> : null}
        <Text style={[styles.label, { color: inactive ? colors.textMuted : foreground }]}>
          {label}
        </Text>
      </View>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  button: {
    minHeight: touchTarget,
    borderRadius: radius.full,
    paddingHorizontal: space[6],
    justifyContent: 'center',
    alignSelf: 'flex-start',
    overflow: 'hidden',
  },
  content: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: space[2],
  },
  label: {
    ...type.label,
    textAlign: 'center',
  },
});
