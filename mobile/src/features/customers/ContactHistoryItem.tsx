import { memo } from 'react';
import { useTranslation } from 'react-i18next';
import { StyleSheet, Text, View } from 'react-native';

import type { ContactHistoryEntry, ContactStatus } from '@/services/customers';
import { radius, space, type, useThemeColors, type ThemeColors } from '@/shared/ui';

import { durationParts, formatServerDateTime } from './customer-format';

type Tone = 'success' | 'danger' | 'warning' | 'accent' | 'neutral';

/** Status pill tones (DESIGN.md "Stany"): finished well, failed, waiting, in progress, other. */
const STATUS_TONE: Record<ContactStatus, Tone> = {
  COMPLETED: 'success',
  ABANDONED: 'danger',
  NOT_REACHED: 'danger',
  ERROR: 'danger',
  IVR: 'warning',
  QUEUED: 'warning',
  ON_HOLD: 'warning',
  ASSIGNED: 'accent',
  ACTIVE: 'accent',
  TRANSFERRED: 'neutral',
  OTHER: 'neutral',
};

function toneColors(tone: Tone, colors: ThemeColors) {
  switch (tone) {
    case 'success':
      return { background: colors.successSoft, text: colors.success };
    case 'danger':
      return { background: colors.dangerSoft, text: colors.dangerText };
    case 'warning':
      return { background: colors.warningSoft, text: colors.warningText };
    case 'accent':
      return { background: colors.accentSoft, text: colors.onAccentSoft };
    case 'neutral':
      return { background: colors.neutralSoft, text: colors.textDefault };
  }
}

/**
 * One contact of the history: when, the status as a soft pill, channel / direction / duration,
 * the disposition, the agent and the notes. Not pressable (no contact detail on mobile yet).
 */
export const ContactHistoryItem = memo(function ContactHistoryItem({
  entry,
}: {
  entry: ContactHistoryEntry;
}) {
  const { t, i18n } = useTranslation();
  const colors = useThemeColors();
  const when = formatServerDateTime(entry.startedAt, i18n.language);
  const status = t(`customers.history.status.${entry.status}`);
  const pill = toneColors(STATUS_TONE[entry.status], colors);
  const duration =
    entry.durationSeconds !== null
      ? t('customers.history.duration', durationParts(entry.durationSeconds))
      : entry.endedAt === null && (entry.status === 'ACTIVE' || entry.status === 'ON_HOLD')
        ? t('customers.history.ongoing')
        : null;
  const facts = [
    t(`customers.history.channel.${entry.channel}`),
    entry.direction ? t(`customers.history.direction.${entry.direction}`) : null,
    duration,
  ].filter(Boolean);
  const disposition =
    entry.dispositionLabel ?? entry.dispositionCode ?? t('customers.history.noDisposition');

  return (
    <View
      testID={`contact-${entry.contactId}`}
      style={[styles.item, { borderBottomColor: colors.borderSubtle }]}
    >
      <View style={styles.top}>
        <Text style={[styles.when, { color: colors.textStrong }]}>{when ?? '—'}</Text>
        <View style={[styles.pill, { backgroundColor: pill.background }]}>
          <Text style={[styles.pillText, { color: pill.text }]}>{status}</Text>
        </View>
      </View>
      <Text style={[styles.caption, { color: colors.textDefault }]}>{facts.join(' · ')}</Text>
      <Text style={[styles.body, { color: colors.textStrong }]}>{disposition}</Text>
      {entry.agentName ? (
        <Text style={[styles.caption, { color: colors.textMuted }]}>
          {t('customers.history.agent', { name: entry.agentName })}
        </Text>
      ) : null}
      {entry.notes ? (
        <Text selectable style={[styles.body, { color: colors.textDefault }]}>
          {entry.notes}
        </Text>
      ) : null}
    </View>
  );
});

const styles = StyleSheet.create({
  item: {
    gap: space[1],
    paddingHorizontal: space[4],
    paddingVertical: space[3],
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  top: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: space[2],
  },
  when: {
    ...type.label,
    flexShrink: 1,
  },
  pill: {
    borderRadius: radius.full,
    paddingHorizontal: space[2] + 2,
    paddingVertical: 2,
  },
  pillText: {
    ...type.badge,
    letterSpacing: 0,
  },
  caption: {
    ...type.caption,
  },
  body: {
    ...type.body,
  },
});
