import { memo } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import { radius, space, type, useThemeColors } from './theme';

export interface Choice {
  id: string;
  label: string;
  /** Colour of a small dot before the label (e.g. a disposition's tone); never the only cue. */
  marker?: string;
  /** A second, muted line under the label (e.g. why an organization cannot be used here). */
  description?: string;
}

export interface ChoiceListProps {
  /** Accessible name of the group. */
  label: string;
  choices: readonly Choice[];
  selectedId: string | null;
  onSelect: (id: string) => void;
  disabled?: boolean;
  /** Marks the group invalid (a required choice is missing after a submit). */
  invalid?: boolean;
  /**
   * Read by TalkBack as the hint of every row while `invalid` (RN has no invalid state for a
   * radio group, so the frame colour would be the only cue): e.g. "Choose a code before saving".
   */
  invalidHint?: string;
  /** Of the group; each row gets `<testID>-<id>`. */
  testID?: string;
}

/**
 * Single choice from a short list (Material list with radio buttons): full-width 56 dp rows, the
 * whole row is the target. Names wrap instead of being cut, so long organization names stay
 * readable. A handful of rows at most (organizations of one e-mail, the dispositions of a
 * contact), so no virtualized list.
 */
export function ChoiceList({
  label,
  choices,
  selectedId,
  onSelect,
  disabled = false,
  invalid = false,
  invalidHint,
  testID,
}: ChoiceListProps) {
  const colors = useThemeColors();
  return (
    <View
      testID={testID}
      accessibilityRole="radiogroup"
      accessibilityLabel={label}
      accessibilityState={{ disabled }}
      style={[
        styles.list,
        {
          borderColor: invalid ? colors.danger : colors.borderSubtle,
          borderWidth: invalid ? 2 : StyleSheet.hairlineWidth,
          backgroundColor: colors.surfaceRaised,
        },
      ]}
    >
      {choices.map((choice, index) => (
        <ChoiceRow
          key={choice.id}
          choice={choice}
          selected={choice.id === selectedId}
          first={index === 0}
          disabled={disabled}
          onSelect={onSelect}
          hint={invalid ? invalidHint : undefined}
          testID={testID ? `${testID}-${choice.id}` : undefined}
        />
      ))}
    </View>
  );
}

const ChoiceRow = memo(function ChoiceRow({
  choice,
  selected,
  first,
  disabled,
  onSelect,
  hint,
  testID,
}: {
  choice: Choice;
  selected: boolean;
  first: boolean;
  disabled: boolean;
  onSelect: (id: string) => void;
  hint: string | undefined;
  testID: string | undefined;
}) {
  const colors = useThemeColors();
  return (
    <Pressable
      testID={testID}
      onPress={() => onSelect(choice.id)}
      disabled={disabled}
      accessibilityRole="radio"
      accessibilityLabel={
        choice.description ? `${choice.label}, ${choice.description}` : choice.label
      }
      accessibilityHint={hint}
      accessibilityState={{ checked: selected, disabled }}
      android_ripple={{ color: colors.accentSoft }}
      style={[
        styles.row,
        !first && { borderTopColor: colors.borderSubtle, borderTopWidth: StyleSheet.hairlineWidth },
        selected && { backgroundColor: colors.accentSoft },
      ]}
    >
      <View
        importantForAccessibility="no"
        style={[styles.radio, { borderColor: selected ? colors.accent : colors.borderControl }]}
      >
        {selected ? <View style={[styles.dot, { backgroundColor: colors.accent }]} /> : null}
      </View>
      {/* The marker sits closer to its label than the radio does (own, smaller gap). */}
      <View style={styles.labelRow}>
        {choice.marker ? (
          <View
            testID={testID ? `${testID}-marker` : undefined}
            importantForAccessibility="no"
            style={[styles.marker, { backgroundColor: choice.marker }]}
          />
        ) : null}
        <View style={styles.texts}>
          <Text
            style={[
              styles.text,
              { color: selected ? colors.onAccentSoft : colors.textStrong },
              selected && styles.selectedText,
            ]}
          >
            {choice.label}
          </Text>
          {choice.description ? (
            <Text
              testID={testID ? `${testID}-description` : undefined}
              style={[
                styles.description,
                { color: selected ? colors.onAccentSoft : colors.textMuted },
              ]}
            >
              {choice.description}
            </Text>
          ) : null}
        </View>
      </View>
    </Pressable>
  );
});

const styles = StyleSheet.create({
  list: {
    borderRadius: radius.md,
    overflow: 'hidden',
  },
  row: {
    minHeight: 56,
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[4],
    paddingHorizontal: space[4],
    paddingVertical: space[3],
  },
  radio: {
    width: 20,
    height: 20,
    borderRadius: radius.full,
    borderWidth: 2,
    alignItems: 'center',
    justifyContent: 'center',
  },
  dot: {
    width: 10,
    height: 10,
    borderRadius: radius.full,
  },
  labelRow: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
  },
  marker: {
    width: 10,
    height: 10,
    borderRadius: radius.full,
  },
  texts: {
    flex: 1,
    gap: space[1],
  },
  text: {
    ...type.body,
  },
  description: {
    ...type.caption,
  },
  selectedText: {
    fontWeight: '600',
  },
});
