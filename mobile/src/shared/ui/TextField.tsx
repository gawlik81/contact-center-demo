import { forwardRef, useEffect, useState, type ReactNode } from 'react';
import {
  AccessibilityInfo,
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
  type StyleProp,
  type TextInputInstance,
  type TextInputProps,
  type TextStyle,
} from 'react-native';

import { radius, space, touchTarget, type, useThemeColors } from './theme';

export interface TextFieldProps extends Omit<
  TextInputProps,
  'style' | 'secureTextEntry' | 'placeholderTextColor'
> {
  label: string;
  /** Shown under the field and announced; also marks the field invalid. */
  error?: string | null;
  /** Shown under the field when there is no error. */
  hint?: ReactNode;
  /** A password field with a show / hide switch (labels from the caller, already translated). */
  secret?: { show: string; hide: string };
  inputStyle?: StyleProp<TextStyle>;
}

/**
 * Outlined text field (Material 3): a visible label above, 1.5 dp outline (DESIGN.md fields), 2 dp
 * accent outline on focus, error text under it. Never relies on the placeholder as the label.
 */
export const TextField = forwardRef<TextInputInstance, TextFieldProps>(function TextField(
  { label, error, hint, secret, inputStyle, testID, editable = true, onFocus, onBlur, ...input },
  ref,
) {
  const colors = useThemeColors();
  const [focused, setFocused] = useState(false);
  const [revealed, setRevealed] = useState(false);
  const invalid = Boolean(error);
  // A live region mounted together with its text is often silent on TalkBack: say it once.
  useEffect(() => {
    if (error) AccessibilityInfo.announceForAccessibility(error);
  }, [error]);
  const outline = invalid ? colors.danger : focused ? colors.accent : colors.borderControl;

  return (
    <View style={styles.field}>
      <Text style={[styles.label, { color: invalid ? colors.dangerText : colors.textStrong }]}>
        {label}
      </Text>
      <View
        style={[
          styles.box,
          {
            borderColor: outline,
            borderWidth: focused || invalid ? 2 : 1.5,
            backgroundColor: editable ? colors.surfaceRaised : colors.surfaceMuted,
          },
        ]}
      >
        <TextInput
          ref={ref}
          testID={testID}
          accessibilityLabel={label}
          accessibilityState={{ disabled: !editable }}
          aria-invalid={invalid}
          editable={editable}
          secureTextEntry={secret !== undefined && !revealed}
          placeholderTextColor={colors.textMuted}
          selectionColor={colors.accent}
          cursorColor={colors.accent}
          onFocus={(event) => {
            setFocused(true);
            onFocus?.(event);
          }}
          onBlur={(event) => {
            setFocused(false);
            onBlur?.(event);
          }}
          style={[styles.input, { color: colors.textStrong }, inputStyle]}
          {...input}
        />
        {secret ? (
          <Pressable
            testID={testID ? `${testID}-reveal` : undefined}
            onPress={() => setRevealed((value) => !value)}
            accessibilityRole="button"
            accessibilityLabel={revealed ? secret.hide : secret.show}
            hitSlop={4}
            android_ripple={{ color: colors.accentSoft, borderless: false }}
            style={styles.reveal}
          >
            <Text style={[styles.revealText, { color: colors.onAccentSoft }]}>
              {revealed ? secret.hide : secret.show}
            </Text>
          </Pressable>
        ) : null}
      </View>
      {invalid ? (
        <Text
          accessibilityLiveRegion="polite"
          style={[styles.support, { color: colors.dangerText }]}
        >
          {error}
        </Text>
      ) : hint ? (
        typeof hint === 'string' ? (
          <Text style={[styles.support, { color: colors.textMuted }]}>{hint}</Text>
        ) : (
          hint
        )
      ) : null}
    </View>
  );
});

const styles = StyleSheet.create({
  field: {
    gap: space[1] + 2,
  },
  label: {
    ...type.label,
  },
  box: {
    minHeight: touchTarget + 4,
    borderRadius: radius.sm,
    flexDirection: 'row',
    alignItems: 'center',
    overflow: 'hidden',
  },
  input: {
    ...type.body,
    flex: 1,
    minHeight: touchTarget,
    paddingHorizontal: space[3],
    paddingVertical: space[2],
  },
  reveal: {
    minHeight: touchTarget,
    minWidth: touchTarget,
    paddingHorizontal: space[3],
    justifyContent: 'center',
    alignItems: 'center',
  },
  revealText: {
    ...type.label,
  },
  support: {
    ...type.caption,
  },
});
