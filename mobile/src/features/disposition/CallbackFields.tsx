import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import {
  Button,
  Notice,
  TextField,
  radius,
  space,
  touchTarget,
  type,
  useThemeColors,
} from '@/shared/ui';

import { formatDay, formatDayTime, formatTimeOfDay } from './acw-format';
import type { AcwEntry, FieldProblems } from './acw-store';
import { dismissCallbackPickers, pickDate, pickTime } from './callback-picker';
import { startOfDay } from './callback-rules';

export interface CallbackFieldsProps {
  entry: AcwEntry;
  problems: FieldProblems;
  showProblems: boolean;
  now: number;
  onEnable: (enabled: boolean) => void;
  onPhone: (phone: string) => void;
  /** The picked day / time; the store combines it with the draft as it is when the dialog answers. */
  onDay: (day: Date) => void;
  onTimeOfDay: (time: Date) => void;
}

/**
 * The optional callback of the after-contact work: off by default (one tonal button), then the
 * number (prefilled from the call) and the date and time from the native Android dialogs. Once the
 * server created it, it is shown as a fact and cannot be sent twice.
 */
export function CallbackFields({
  entry,
  problems,
  showProblems,
  now,
  onEnable,
  onPhone,
  onDay,
  onTimeOfDay,
}: CallbackFieldsProps) {
  const { t, i18n } = useTranslation();
  const colors = useThemeColors();
  // N1: a dialog still open when the form goes (sign-out, session end, back) goes with it.
  useEffect(() => dismissCallbackPickers, []);
  const locked = entry.saving;
  const { callback, scheduled } = entry;

  if (scheduled) {
    return (
      <Notice tone="neutral" testID="acw-callback-scheduled">
        {t('acw.callback.scheduled', { date: formatDayTime(scheduled.scheduledAt, i18n.language) })}
      </Notice>
    );
  }
  if (!callback.enabled) {
    return (
      <View style={styles.group}>
        <Text style={[styles.description, { color: colors.textDefault }]}>
          {t('acw.callback.description')}
        </Text>
        <Button
          testID="acw-callback-add"
          label={t('acw.callback.add')}
          variant="tonal"
          disabled={locked}
          onPress={() => onEnable(true)}
        />
      </View>
    );
  }

  const phoneError = showProblems && problems.phone ? t(`acw.callback.${problems.phone}`) : null;
  const timeError =
    (showProblems || entry.error?.kind === 'callbackPast') && problems.time
      ? t('acw.callback.timePast')
      : null;
  const day = formatDay(callback.at, i18n.language);
  const time = formatTimeOfDay(callback.at, i18n.language);

  const chooseDay = async () => {
    const picked = await pickDate(new Date(callback.at), startOfDay(now));
    if (picked) onDay(picked);
  };
  const chooseTime = async () => {
    const picked = await pickTime(new Date(callback.at));
    if (picked) onTimeOfDay(picked);
  };

  return (
    <View style={styles.group} testID="acw-callback">
      <Text style={[styles.description, { color: colors.textDefault }]}>
        {t('acw.callback.description')}
      </Text>
      <TextField
        testID="acw-callback-phone"
        label={t('acw.callback.phone')}
        value={callback.phone}
        onChangeText={onPhone}
        editable={!locked}
        keyboardType="phone-pad"
        autoComplete="off"
        importantForAutofill="no"
        error={phoneError}
      />
      <View style={styles.when}>
        <PickerField
          testID="acw-callback-date"
          label={t('acw.callback.date')}
          value={day}
          hint={t('acw.callback.dateHint')}
          invalid={timeError !== null}
          disabled={locked}
          onPress={() => void chooseDay()}
        />
        <PickerField
          testID="acw-callback-time"
          label={t('acw.callback.time')}
          value={time}
          hint={t('acw.callback.timeHint')}
          invalid={timeError !== null}
          disabled={locked}
          onPress={() => void chooseTime()}
        />
      </View>
      {timeError ? <FieldError testID="acw-callback-time-error" text={timeError} /> : null}
      <Button
        testID="acw-callback-remove"
        label={t('acw.callback.remove')}
        variant="text"
        disabled={locked}
        onPress={() => onEnable(false)}
      />
    </View>
  );
}

/**
 * An outlined field that opens a native dialog (Material "read-only field with a picker"): label
 * above, the value inside, one touch target; TalkBack reads label and value as one button.
 */
function PickerField({
  label,
  value,
  hint,
  invalid,
  disabled,
  onPress,
  testID,
}: {
  label: string;
  value: string;
  hint: string;
  invalid: boolean;
  disabled: boolean;
  onPress: () => void;
  testID: string;
}) {
  const colors = useThemeColors();
  return (
    <View style={styles.pickerField}>
      <Text
        importantForAccessibility="no"
        style={[styles.label, { color: invalid ? colors.dangerText : colors.textStrong }]}
      >
        {label}
      </Text>
      <Pressable
        testID={testID}
        onPress={onPress}
        disabled={disabled}
        accessibilityRole="button"
        accessibilityLabel={`${label}: ${value}`}
        accessibilityHint={hint}
        accessibilityState={{ disabled }}
        aria-invalid={invalid}
        android_ripple={{ color: colors.accentSoft }}
        style={[
          styles.pickerBox,
          {
            borderColor: invalid ? colors.danger : colors.borderControl,
            borderWidth: invalid ? 2 : 1.5,
            backgroundColor: disabled ? colors.surfaceMuted : colors.surfaceRaised,
          },
        ]}
      >
        <Text style={[styles.value, { color: colors.textStrong }]}>{value}</Text>
      </Pressable>
    </View>
  );
}

function FieldError({ text, testID }: { text: string; testID: string }) {
  const colors = useThemeColors();
  return (
    <Text
      testID={testID}
      accessibilityLiveRegion="polite"
      style={[styles.error, { color: colors.dangerText }]}
    >
      {text}
    </Text>
  );
}

const styles = StyleSheet.create({
  group: {
    gap: space[3],
  },
  description: {
    ...type.body,
  },
  when: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: space[3],
  },
  pickerField: {
    flexGrow: 1,
    flexBasis: 140,
    gap: space[1] + 2,
  },
  label: {
    ...type.label,
  },
  pickerBox: {
    minHeight: touchTarget + 4,
    borderRadius: radius.sm,
    justifyContent: 'center',
    paddingHorizontal: space[3],
    paddingVertical: space[2],
    overflow: 'hidden',
  },
  value: {
    ...type.body,
  },
  error: {
    ...type.caption,
  },
});
