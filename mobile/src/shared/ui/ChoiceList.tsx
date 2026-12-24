import { memo } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import { radius, space, type, useThemeColors } from './theme';

export interface Choice {
  id: string;
  label: string;
}

export interface ChoiceListProps {
  /** Accessible name of the group. */
  label: string;
  choices: readonly Choice[];
  selectedId: string | null;
  onSelect: (id: string) => void;
  disabled?: boolean;
  testID?: string;
}

/**
 * Single choice from a short list (Material list with radio buttons): full-width 56 dp rows, the
 * whole row is the target. Names wrap instead of being cut, so long organization names stay
 * readable. A handful of rows at most (organizations of one e-mail), so no virtualized list.
 */
export function ChoiceList({
  label,
  choices,
  selectedId,
  onSelect,
  disabled = false,
  testID,
}: ChoiceListProps) {
  const colors = useThemeColors();
  return (
    <View
      testID={testID}
      accessibilityRole="radiogroup"
      accessibilityLabel={label}
      style={[
        styles.list,
        { borderColor: colors.borderSubtle, backgroundColor: colors.surfaceRaised },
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
}: {
  choice: Choice;
  selected: boolean;
  first: boolean;
  disabled: boolean;
  onSelect: (id: string) => void;
}) {
  const colors = useThemeColors();
  return (
    <Pressable
      onPress={() => onSelect(choice.id)}
      disabled={disabled}
      accessibilityRole="radio"
      accessibilityLabel={choice.label}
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
      <Text
        style={[
          styles.text,
          { color: selected ? colors.onAccentSoft : colors.textStrong },
          selected && styles.selectedText,
        ]}
      >
        {choice.label}
      </Text>
    </Pressable>
  );
});

const styles = StyleSheet.create({
  list: {
    borderWidth: StyleSheet.hairlineWidth,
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
  text: {
    ...type.body,
    flex: 1,
  },
  selectedText: {
    fontWeight: '600',
  },
});
