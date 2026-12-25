import { useIsFocused } from 'expo-router';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
  AccessibilityInfo,
  ActivityIndicator,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { SELECTABLE_STATUSES, isSystemStatus } from '@/features/status/agent-status-store';
import { StatusPicker } from '@/features/status/StatusPicker';
import { formatDuration, formatSince, statusTone } from '@/features/status/status-format';
import { agentStatus, useAgentStatus, useRealtimeState } from '@/features/status/use-agent-status';
import { realtime } from '@/services/realtime/realtime';
import type { RealtimeState } from '@/services/realtime';
import type { AgentStatus } from '@/shared/models';
import { Button, Notice, Section, radius, space, type, useThemeColors } from '@/shared/ui';

/** The time in status moves in whole minutes; a 15 s tick keeps it at most 15 s late. */
const CLOCK_TICK_MS = 15_000;

/**
 * Status tab, the first tab and the `/` route of a signed-in agent (MOB-007): the current status
 * and how long it lasts, the way to change it, the server's automatic OFFLINE explained, and the
 * live connection in one quiet line. The server is the source of truth; a change shows once it
 * accepted it.
 */
export default function StatusScreen() {
  const { t, i18n } = useTranslation();
  const colors = useThemeColors();
  const snapshot = useAgentStatus();
  const connection = useRealtimeState();
  const now = useClock(useIsFocused());
  const { status, statusSince, changing } = snapshot;
  const autoOffline = snapshot.autoOffline && status === 'OFFLINE';
  const changeError = t(snapshot.changeRefused ? 'status.changeRefused' : 'status.changeFailed');
  useStatusAnnouncement(status, autoOffline);

  const select = (next: AgentStatus) => void agentStatus.change(next);

  return (
    // The tab header covers the top inset and the tab bar the bottom one.
    <SafeAreaView edges={['left', 'right']} style={styles.safeArea}>
      <ScrollView testID="status-screen" contentContainerStyle={styles.content}>
        {autoOffline ? (
          <View testID="auto-offline" style={styles.group}>
            <Notice tone="warning" announcement={t('status.autoOfflineTitle')}>
              <Text style={styles.noticeTitle}>{t('status.autoOfflineTitle')}</Text>
              {'\n'}
              {t(
                snapshot.autoOfflineCause === 'PRESENCE_TIMEOUT'
                  ? 'status.autoOfflineBody'
                  : 'status.autoOfflineBodyUnknown',
              )}
            </Notice>
            <Button
              testID="auto-offline-resume"
              label={t('status.autoOfflineAction')}
              busy={changing === 'AVAILABLE'}
              disabled={changing !== null}
              onPress={() => select('AVAILABLE')}
            />
          </View>
        ) : null}

        {status !== null && statusSince !== null ? (
          <CurrentStatus
            status={status}
            since={formatSince(statusSince, now, i18n.language)}
            duration={formatDuration(t, now - statusSince)}
          />
        ) : snapshot.loadFailed ? (
          <View style={styles.group}>
            <Notice tone="danger" testID="status-load-failed" announcement={t('status.loadFailed')}>
              {t('status.loadFailed')}
            </Notice>
            <Button
              testID="status-reload"
              label={t('status.retry')}
              variant="tonal"
              busy={snapshot.loading}
              onPress={() => agentStatus.reload()}
            />
          </View>
        ) : (
          <View testID="status-loading" accessibilityLiveRegion="polite" style={styles.loading}>
            <ActivityIndicator color={colors.accent} />
            <Text style={[styles.body, { color: colors.textDefault }]}>{t('status.loading')}</Text>
          </View>
        )}

        <ConnectionLine state={connection} />

        {status !== null ? (
          <Section title={t('status.changeHeading')} testID="status-change">
            <StatusPicker
              statuses={SELECTABLE_STATUSES}
              current={status}
              changing={changing}
              onSelect={select}
            />
            {isSystemStatus(status) ? (
              <Text
                testID="status-system-note"
                style={[styles.caption, { color: colors.textMuted }]}
              >
                {t('status.systemStatusNote', { status: t(`status.label.${status}`) })}
              </Text>
            ) : null}
            {snapshot.changeFailed ? (
              <Notice tone="danger" testID="status-change-failed" announcement={changeError}>
                {changeError}
              </Notice>
            ) : null}
          </Section>
        ) : null}

        <Text style={[styles.caption, { color: colors.textMuted }]}>
          {t('status.foregroundOnly')}
        </Text>
      </ScrollView>
    </SafeAreaView>
  );
}

/** The current status on its own soft colour: one element for TalkBack, read in one sentence. */
function CurrentStatus({
  status,
  since,
  duration,
}: {
  status: AgentStatus;
  since: string;
  duration: string;
}) {
  const { t } = useTranslation();
  const colors = useThemeColors();
  const tone = statusTone(status, colors);
  const label = t(`status.label.${status}`);
  return (
    <View
      testID="current-status"
      accessible
      accessibilityLabel={t('status.currentA11y', { status: label, time: since, duration })}
      style={[styles.current, { backgroundColor: tone.soft }]}
    >
      <View style={styles.currentHeading}>
        <View style={[styles.currentDot, { backgroundColor: tone.strong }]} />
        <Text style={[styles.label, { color: tone.strong }]}>{t('status.current')}</Text>
      </View>
      <Text style={[styles.display, { color: tone.strong }]}>{label}</Text>
      <View style={styles.currentMeta}>
        <Text style={[styles.body, { color: tone.strong }]}>
          {t('status.since', { time: since })}
        </Text>
        <Text style={[styles.value, { color: tone.strong }]}>{duration}</Text>
      </View>
    </View>
  );
}

/**
 * The live connection, calm: a small dot and a short line; only a refusal by the server asks for
 * an action. Spoken politely when it changes, never as an alert.
 */
function ConnectionLine({ state }: { state: RealtimeState }) {
  const { t } = useTranslation();
  const colors = useThemeColors();
  if (state === 'forbidden' || state === 'sessionExpired') {
    return (
      <View style={styles.group} testID="connection-line">
        <Notice tone="warning">
          {t(state === 'forbidden' ? 'ws.forbidden' : 'ws.sessionExpired')}
        </Notice>
        <Button
          testID="connection-retry"
          label={t('ws.retry')}
          variant="tonal"
          onPress={() => realtime.retry()}
        />
      </View>
    );
  }
  const live = state === 'connected';
  // No network: a still dot, nothing is being tried (a spinner would promise progress).
  const still = live || state === 'offline';
  const text =
    state === 'connected'
      ? t('ws.connected')
      : state === 'offline'
        ? t('ws.offline')
        : state === 'reconnecting'
          ? t('ws.reconnecting')
          : t('ws.connecting');
  return (
    <View testID="connection-line" accessibilityLiveRegion="polite" style={styles.connection}>
      {still ? (
        <View
          importantForAccessibility="no"
          style={[
            styles.connectionDot,
            { backgroundColor: live ? colors.connected : colors.textMuted },
          ]}
        />
      ) : (
        <ActivityIndicator size="small" color={colors.textMuted} />
      )}
      <Text style={[styles.caption, styles.connectionText, { color: colors.textDefault }]}>
        {text}
      </Text>
    </View>
  );
}

/**
 * Tells TalkBack about every status change after the first read, the agent's own and those from
 * elsewhere (web app, supervisor, server). An explicit announcement, not a live region on the
 * status card: the card's label carries the ticking duration, which would be re-read each minute.
 * The automatic OFFLINE is announced by its notice instead (one message, not two).
 */
function useStatusAnnouncement(status: AgentStatus | null, autoOffline: boolean): void {
  const { t } = useTranslation();
  const previous = useRef(status);
  useEffect(() => {
    const before = previous.current;
    previous.current = status;
    if (before === null || status === null || before === status || autoOffline) return;
    AccessibilityInfo.announceForAccessibility(
      t('status.changed', { status: t(`status.label.${status}`) }),
    );
  }, [status, autoOffline, t]);
}

/** Device time, ticking while the screen is focused (the time in status). */
function useClock(active: boolean): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!active) return;
    // Back on this tab: catch up at once (the clock did not tick while the tab was hidden).
    const catchUp = setTimeout(() => setNow(Date.now()), 0);
    const timer = setInterval(() => setNow(Date.now()), CLOCK_TICK_MS);
    return () => {
      clearTimeout(catchUp);
      clearInterval(timer);
    };
  }, [active]);
  return now;
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
  },
  content: {
    padding: space[4],
    gap: space[4],
  },
  group: {
    gap: space[3],
  },
  current: {
    borderRadius: radius.lg,
    padding: space[4],
    gap: space[1],
  },
  currentHeading: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[2],
  },
  currentDot: {
    width: 10,
    height: 10,
    borderRadius: radius.full,
  },
  currentMeta: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    alignItems: 'baseline',
    columnGap: space[3],
    rowGap: space[1],
  },
  loading: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    paddingVertical: space[4],
  },
  connection: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    minHeight: 24,
  },
  connectionDot: {
    width: 10,
    height: 10,
    borderRadius: radius.full,
  },
  connectionText: {
    flex: 1,
  },
  noticeTitle: {
    fontWeight: '600',
  },
  display: {
    ...type.display,
  },
  label: {
    ...type.label,
  },
  body: {
    ...type.body,
  },
  value: {
    ...type.value,
  },
  caption: {
    ...type.caption,
  },
});
