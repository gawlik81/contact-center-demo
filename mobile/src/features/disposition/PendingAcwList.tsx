import { router } from 'expo-router';
import { useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { AccessibilityInfo, StyleSheet, Text, View } from 'react-native';

import { formatDuration, formatSince } from '@/features/status/status-format';
import { Button, Notice, radius, space, type, useThemeColors } from '@/shared/ui';

import { callerOf } from './acw-format';
import type { AcwEntry } from './acw-store';
import { acw as acwStore, useAcw } from './use-acw';

/**
 * The after-contact work waiting on the Status tab (MOB-009): one block per contact, in the
 * "after contact" colour of DESIGN.md (time / time-soft), first on the screen, so a cold start or a
 * session restore shows it at once. The form opens on its own screen (`/acw/[id]`). Announced once
 * when a new contact starts waiting. A first read that failed says so, with a retry (S3): a cold
 * start without network must not look like "nothing to save".
 */
export function PendingAcwList({ now }: { now: number }) {
  const { t } = useTranslation();
  const { entries, loadFailed } = useAcw();
  useNewEntryAnnouncement(entries);
  if (entries.length === 0 && !loadFailed) return null;
  return (
    <View testID="acw-pending" style={styles.list}>
      {loadFailed ? (
        <Notice
          tone="warning"
          testID="acw-load-failed"
          announcement={t('acw.pending.loadFailed')}
          footer={
            <View style={styles.retry}>
              <Button
                testID="acw-load-retry"
                label={t('acw.pending.retry')}
                variant="tonal"
                onPress={() => acwStore.refresh()}
              />
            </View>
          }
        >
          {t('acw.pending.loadFailed')}
        </Notice>
      ) : null}
      {entries.map((entry) => (
        <PendingAcwCard key={entry.acw.contactId} entry={entry} now={now} />
      ))}
    </View>
  );
}

function PendingAcwCard({ entry, now }: { entry: AcwEntry; now: number }) {
  const { t, i18n } = useTranslation();
  const colors = useThemeColors();
  const { acw, gone } = entry;
  const heading = t(gone ? 'acw.pending.goneHeading' : 'acw.pending.heading');
  const caller = callerOf(t, acw);
  const ended =
    acw.wrapUpStartedAt !== null
      ? t('acw.ended', { time: formatSince(acw.wrapUpStartedAt, now, i18n.language) })
      : null;
  const elapsed =
    acw.wrapUpStartedAt !== null
      ? t('acw.acwTime', { duration: formatDuration(t, now - acw.wrapUpStartedAt) })
      : null;
  const details = gone
    ? t('acw.pending.goneDescription')
    : [ended, elapsed].filter(Boolean).join(' · ');

  return (
    <View
      testID={`acw-pending-${acw.contactId}`}
      style={[styles.card, { backgroundColor: gone ? colors.warningSoft : colors.timeSoft }]}
    >
      <View accessible accessibilityLabel={`${heading}. ${caller}. ${details}`} style={styles.text}>
        <Text style={[styles.heading, { color: gone ? colors.warningText : colors.time }]}>
          {heading}
        </Text>
        <Text style={[styles.caller, { color: colors.textStrong }]} numberOfLines={2}>
          {caller}
        </Text>
        {details ? (
          <Text style={[styles.details, { color: colors.textDefault }]}>{details}</Text>
        ) : null}
      </View>
      <Button
        testID={`acw-open-${acw.contactId}`}
        label={t(gone ? 'acw.pending.goneOpen' : 'acw.pending.open')}
        accessibilityHint={t('acw.pending.openHint')}
        onPress={() => router.push({ pathname: '/acw/[id]', params: { id: acw.contactId } })}
      />
    </View>
  );
}

/** Says once that a contact waits for its result (also after a cold start restored it). */
function useNewEntryAnnouncement(entries: readonly AcwEntry[]): void {
  const { t } = useTranslation();
  const known = useRef(new Set<string>());
  useEffect(() => {
    const fresh = entries.filter((e) => !e.gone && !known.current.has(e.acw.contactId));
    known.current = new Set(entries.map((e) => e.acw.contactId));
    const first = fresh[0];
    if (first) {
      AccessibilityInfo.announceForAccessibility(
        `${t('acw.pending.heading')}: ${callerOf(t, first.acw)}`,
      );
    }
  }, [entries, t]);
}

const styles = StyleSheet.create({
  list: {
    gap: space[3],
  },
  retry: {
    alignItems: 'flex-start',
    paddingTop: space[2],
  },
  card: {
    borderRadius: radius.lg,
    padding: space[4],
    gap: space[3],
  },
  text: {
    gap: space[1],
  },
  heading: {
    ...type.label,
  },
  caller: {
    ...type.title,
  },
  details: {
    ...type.body,
  },
});
