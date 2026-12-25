import { memo } from 'react';
import { useTranslation } from 'react-i18next';
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native';

import type { AgentStatus } from '@/shared/models';
import { radius, space, type, useThemeColors } from '@/shared/ui';

import { statusTone } from './status-format';

export interface StatusPickerProps {
  statuses: readonly AgentStatus[];
  current: AgentStatus | null;
  /** The status being set; its row shows a spinner and every row is blocked meanwhile. */
  changing: AgentStatus | null;
  onSelect: (status: AgentStatus) => void;
}

/**
 * The statuses an agent can set, as a radio group (Material list, 56 dp rows, the whole row is the
 * target). Each row carries the status colour as a dot next to its name, never colour alone. The
 * change applies on tap, after the server accepts it.
 */
export function StatusPicker({ statuses, current, changing, onSelect }: StatusPickerProps) {
  const { t } = useTranslation();
  const colors = useThemeColors();
  return (
    <View
      testID="status-picker"
      accessibilityRole="radiogroup"
      accessibilityLabel={t('status.changeHeading')}
      style={[
        styles.list,
        { borderColor: colors.borderSubtle, backgroundColor: colors.surfaceRaised },
      ]}
    >
      {statuses.map((status, index) => (
        <StatusRow
          key={status}
          status={status}
          label={t(`status.label.${status}`)}
          selected={status === current}
          busy={status === changing}
          disabled={changing !== null}
          first={index === 0}
          onSelect={onSelect}
        />
      ))}
    </View>
  );
}

const StatusRow = memo(function StatusRow({
  status,
  label,
  selected,
  busy,
  disabled,
  first,
  onSelect,
}: {
  status: AgentStatus;
  label: string;
  selected: boolean;
  busy: boolean;
  disabled: boolean;
  first: boolean;
  onSelect: (status: AgentStatus) => void;
}) {
  const colors = useThemeColors();
  const tone = statusTone(status, colors);
  return (
    <Pressable
      testID={`status-option-${status}`}
      onPress={() => onSelect(status)}
      disabled={disabled}
      accessibilityRole="radio"
      accessibilityLabel={label}
      accessibilityState={{ checked: selected, disabled, busy }}
      android_ripple={{ color: colors.accentSoft }}
      style={[
        styles.row,
        !first && { borderTopColor: colors.borderSubtle, borderTopWidth: StyleSheet.hairlineWidth },
        selected && { backgroundColor: colors.accentSoft },
      ]}
    >
      <View importantForAccessibility="no" style={[styles.dot, { backgroundColor: tone.strong }]} />
      <Text
        style={[
          styles.text,
          { color: selected ? colors.onAccentSoft : colors.textStrong },
          selected && styles.selectedText,
        ]}
      >
        {label}
      </Text>
      <View importantForAccessibility="no-hide-descendants" style={styles.trailing}>
        {busy ? (
          <ActivityIndicator size="small" color={colors.accent} />
        ) : (
          <View
            style={[styles.radio, { borderColor: selected ? colors.accent : colors.borderControl }]}
          >
            {selected ? (
              <View style={[styles.radioDot, { backgroundColor: colors.accent }]} />
            ) : null}
          </View>
        )}
      </View>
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
    gap: space[3],
    paddingHorizontal: space[4],
    paddingVertical: space[3],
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
  trailing: {
    width: 24,
    alignItems: 'center',
  },
  radio: {
    width: 20,
    height: 20,
    borderRadius: radius.full,
    borderWidth: 2,
    alignItems: 'center',
    justifyContent: 'center',
  },
  radioDot: {
    width: 10,
    height: 10,
    borderRadius: radius.full,
  },
});
