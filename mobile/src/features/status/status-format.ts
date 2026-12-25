import type { TFunction } from 'i18next';

import type { AgentStatus } from '@/shared/models';
import type { ThemeColors } from '@/shared/ui';

/** Colour pair of a status (DESIGN.md: soft background, text of the same hue; web tones). */
export function statusTone(status: AgentStatus, colors: ThemeColors) {
  switch (status) {
    case 'AVAILABLE':
      return { soft: colors.successSoft, strong: colors.success };
    case 'BUSY':
      return { soft: colors.dangerSoft, strong: colors.dangerText };
    case 'BREAK':
      return { soft: colors.warningSoft, strong: colors.warningText };
    case 'AFTER_CONTACT':
      return { soft: colors.timeSoft, strong: colors.time };
    case 'OFFLINE':
      return { soft: colors.neutralSoft, strong: colors.textDefault };
  }
}

/** Time in the status: "under a minute", "12 min", "1 h 05 min" (whole minutes, rounded down). */
export function formatDuration(t: TFunction, elapsedMs: number): string {
  const totalMinutes = Math.floor(Math.max(0, elapsedMs) / 60_000);
  if (totalMinutes < 1) return t('status.durationUnderMinute');
  if (totalMinutes < 60) return t('status.durationMinutes', { minutes: totalMinutes });
  const hours = Math.floor(totalMinutes / 60);
  const minutes = String(totalMinutes % 60).padStart(2, '0');
  return t('status.durationHours', { hours, minutes });
}

/**
 * Start of the status on the device clock: the time today, with the date for an earlier day
 * (e.g. an OFFLINE since yesterday). Locale formats via Intl; plain HH:MM if Intl fails.
 */
export function formatSince(sinceMs: number, nowMs: number, language: string): string {
  const since = new Date(sinceMs);
  const now = new Date(nowMs);
  const sameDay =
    since.getFullYear() === now.getFullYear() &&
    since.getMonth() === now.getMonth() &&
    since.getDate() === now.getDate();
  try {
    return new Intl.DateTimeFormat(language, {
      hour: '2-digit',
      minute: '2-digit',
      ...(sameDay ? {} : { day: 'numeric', month: 'numeric' }),
    }).format(since);
  } catch {
    const time = `${pad(since.getHours())}:${pad(since.getMinutes())}`;
    return sameDay ? time : `${since.getDate()}.${pad(since.getMonth() + 1)} ${time}`;
  }
}

const pad = (n: number) => String(n).padStart(2, '0');
