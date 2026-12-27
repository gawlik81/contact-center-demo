import { router, useIsFocused, useLocalSearchParams } from 'expo-router';
import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import {
  AccessibilityInfo,
  ActivityIndicator,
  KeyboardAvoidingView,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { CallbackFields } from '@/features/disposition/CallbackFields';
import { DispositionChoices } from '@/features/disposition/DispositionChoices';
import { callerOf, choiceLabel, formatDayTime } from '@/features/disposition/acw-format';
import {
  STATUS_BEFORE_POST_DISPOSITION,
  postDispositionStatus,
  fieldProblems,
  type AcwEntry,
  type SaveError,
  type SavedAcw,
} from '@/features/disposition/acw-store';
import { MAX_NOTES_LENGTH } from '@/features/disposition/disposition-codes';
import { acw, useAcw } from '@/features/disposition/use-acw';
import { formatDuration, formatSince } from '@/features/status/status-format';
import { useAgentStatus } from '@/features/status/use-agent-status';
import { useVoice } from '@/features/voice/use-voice';
import { isReadyForCalls } from '@/features/voice/voice-registration-store';
import { messageText } from '@/shared/i18n/api-error-message';
import { useClock } from '@/shared/time/use-clock';
import {
  Button,
  EmptyState,
  Notice,
  TextField,
  radius,
  space,
  type,
  useThemeColors,
} from '@/shared/ui';

/** The time after the call moves in whole minutes; a 15 s tick keeps it at most 15 s late. */
const CLOCK_TICK_MS = 15_000;

/**
 * After-contact work of one call (`/acw/[id]`, MOB-009): the disposition (the contact's own
 * codes, as in the web app), an optional note and an optional callback, then one save. The form
 * lives in the ACW store, so leaving the screen, a failed save or a session refresh never loses
 * what was typed; only the end of the session wipes it. The route carries the contact id only.
 */
export default function AcwScreen() {
  const params = useLocalSearchParams<{ id: string }>();
  const contactId = typeof params.id === 'string' ? params.id : '';
  const snapshot = useAcw();
  const entry = snapshot.entries.find((e) => e.acw.contactId === contactId) ?? null;
  const saved = snapshot.saved[contactId] ?? null;
  const now = useClock(useIsFocused(), CLOCK_TICK_MS);
  const hasEntry = entry !== null;

  useEffect(() => {
    if (hasEntry) acw.ensureChoices(contactId);
  }, [contactId, hasEntry]);

  if (saved) return <SavedView contactId={contactId} saved={saved} />;
  if (!entry) {
    return (
      <MissingView
        state={snapshot.loaded ? 'missing' : snapshot.loadFailed ? 'failed' : 'loading'}
      />
    );
  }
  if (entry.gone) return <GoneView entry={entry} />;
  return <AcwForm entry={entry} now={now} />;
}

function AcwForm({ entry, now }: { entry: AcwEntry; now: number }) {
  const { t, i18n } = useTranslation();
  const colors = useThemeColors();
  const { acw: contact, choices, saving } = entry;
  const id = contact.contactId;
  const problems = fieldProblems(entry, now);
  const showProblems = entry.submitAttempted;
  const agentStatus = useAgentStatus().status;
  // What a save will do to the status, as `statusAfterSave` decides it (S2): AVAILABLE when this
  // phone takes the calls, else BREAK (MOB-010), and why.
  const readyForCalls = isReadyForCalls(useVoice());
  const target = postDispositionStatus(readyForCalls);
  const statusNote =
    agentStatus === null
      ? null
      : agentStatus === STATUS_BEFORE_POST_DISPOSITION
        ? t(readyForCalls ? 'acw.save.statusNoteReady' : 'acw.save.statusNoteNotReady', {
            status: t(`status.label.${target}`),
          })
        : t('acw.save.statusNoteKeep', { status: t(`status.label.${agentStatus}`) });
  const saveError = saveErrorText(t, entry.error);
  const fixFields =
    showProblems &&
    !saving &&
    (problems.code !== null || problems.phone !== null || problems.time !== null);
  const meta = [
    contact.direction ? t(`acw.direction.${contact.direction}`) : null,
    contact.queueName ? t('acw.queue', { queue: contact.queueName }) : null,
  ].filter(Boolean);
  const timing =
    contact.wrapUpStartedAt !== null
      ? [
          t('acw.ended', { time: formatSince(contact.wrapUpStartedAt, now, i18n.language) }),
          t('acw.acwTime', { duration: formatDuration(t, now - contact.wrapUpStartedAt) }),
        ]
      : [];

  return (
    <SafeAreaView edges={['left', 'right', 'bottom']} style={styles.flex}>
      <KeyboardAvoidingView behavior="padding" style={styles.flex}>
        <ScrollView
          testID="acw-form"
          contentContainerStyle={styles.content}
          keyboardShouldPersistTaps="handled"
          keyboardDismissMode="on-drag"
        >
          {/* Who and when: one element for TalkBack. The ACW time is a visual clock only. */}
          <View accessible style={styles.header} testID="acw-header">
            <Text style={[styles.caller, { color: colors.textStrong }]}>
              {callerOf(t, contact)}
            </Text>
            {meta.length > 0 ? (
              <Text style={[styles.meta, { color: colors.textDefault }]}>{meta.join(' · ')}</Text>
            ) : null}
            {timing.length > 0 ? (
              <Text style={[styles.meta, { color: colors.time }]}>{timing.join(' · ')}</Text>
            ) : null}
          </View>

          <View style={styles.block}>
            <Text accessibilityRole="header" style={[styles.heading, { color: colors.textStrong }]}>
              {t('acw.code.heading')}
            </Text>
            {choices.status === 'ready' ? (
              <>
                <DispositionChoices
                  label={t('acw.code.heading')}
                  choices={choices.choices.map((c) => ({ ...c, label: choiceLabel(t, c) }))}
                  selected={entry.code}
                  onSelect={(code) => acw.setCode(id, code)}
                  disabled={saving}
                  invalid={showProblems && problems.code !== null}
                  invalidHint={t('acw.code.required')}
                />
                {choices.fallback ? (
                  <Notice tone="warning" testID="acw-codes-fallback">
                    {t('acw.code.fallback')}
                  </Notice>
                ) : null}
              </>
            ) : (
              <View testID="acw-codes-loading" accessibilityLiveRegion="polite" style={styles.row}>
                <ActivityIndicator color={colors.accent} />
                <Text style={[styles.meta, { color: colors.textDefault }]}>
                  {t('acw.code.loading')}
                </Text>
              </View>
            )}
            {showProblems && problems.code ? (
              <Text
                testID="acw-code-error"
                accessibilityLiveRegion="polite"
                style={[styles.fieldError, { color: colors.dangerText }]}
              >
                {t('acw.code.required')}
              </Text>
            ) : null}
          </View>

          <TextField
            testID="acw-notes"
            label={t('acw.notes.label')}
            placeholder={t('acw.notes.placeholder')}
            value={entry.notes}
            onChangeText={(text) => acw.setNotes(id, text)}
            editable={!saving}
            multiline
            maxLength={MAX_NOTES_LENGTH}
            textAlignVertical="top"
            autoCapitalize="sentences"
            importantForAutofill="no"
            inputStyle={styles.notes}
            hint={t('acw.notes.count', { count: entry.notes.length, max: MAX_NOTES_LENGTH })}
          />

          <View style={styles.block}>
            <Text accessibilityRole="header" style={[styles.heading, { color: colors.textStrong }]}>
              {t('acw.callback.heading')}
            </Text>
            <CallbackFields
              entry={entry}
              problems={problems}
              showProblems={showProblems}
              now={now}
              onEnable={(enabled) => acw.setCallbackEnabled(id, enabled)}
              onPhone={(phone) => acw.setCallbackPhone(id, phone)}
              onDay={(day) => acw.setCallbackDay(id, day)}
              onTimeOfDay={(time) => acw.setCallbackTimeOfDay(id, time)}
            />
          </View>

          <View style={[styles.block, styles.footer, { borderTopColor: colors.borderSubtle }]}>
            {entry.error?.kind === 'anonymized' ? (
              <View style={styles.block}>
                <Notice tone="danger" testID="acw-error" announcement={t('acw.notes.anonymized')}>
                  {t('acw.notes.anonymized')}
                </Notice>
                <Button
                  testID="acw-clear-notes"
                  label={t('acw.notes.clear')}
                  variant="tonal"
                  onPress={() => acw.clearNotes(id)}
                />
              </View>
            ) : saveError ? (
              <Notice tone="danger" testID="acw-error" announcement={saveError}>
                {saveError}
              </Notice>
            ) : fixFields ? (
              <Notice tone="danger" testID="acw-fix-fields" announcement={t('acw.save.fixFields')}>
                {t('acw.save.fixFields')}
              </Notice>
            ) : null}
            <Button
              testID="acw-save"
              label={t('acw.save.button')}
              block
              busy={saving}
              accessibilityHint={statusNote ?? undefined}
              onPress={() => void acw.save(id)}
            />
            {statusNote ? (
              <Text testID="acw-status-note" style={[styles.caption, { color: colors.textMuted }]}>
                {statusNote}
              </Text>
            ) : null}
          </View>
        </ScrollView>
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}

/** Text of a save error shown above the button (the anonymised case has its own block). */
function saveErrorText(
  t: ReturnType<typeof useTranslation>['t'],
  error: SaveError | null,
): string | null {
  if (!error) return null;
  switch (error.kind) {
    case 'anonymized':
    case 'gone':
    case 'callbackPast':
      return null;
    case 'conflict':
      return t('acw.save.conflict');
    case 'callbackForbidden':
      return t('acw.callback.forbidden');
    case 'failed':
      return `${t(FAILED_TEXT[error.step])} ${messageText(t, error.message)}`;
  }
}

const FAILED_TEXT = {
  callbackCheck: 'acw.save.callbackCheckFailed',
  callback: 'acw.save.callbackFailed',
  callbackUnknown: 'acw.save.callbackUnknown',
  disposition: 'acw.save.failed',
} as const;

/** Saved: what happened, what the status is now, and the way to change it. */
function SavedView({ contactId, saved }: { contactId: string; saved: SavedAcw }) {
  const { t, i18n } = useTranslation();
  const colors = useThemeColors();
  const status = t(`status.label.${saved.targetStatus}`);
  const current = saved.agentStatus ? t(`status.label.${saved.agentStatus}`) : null;
  const title = t('acw.saved.title');
  useEffect(() => {
    AccessibilityInfo.announceForAccessibility(title);
  }, [title]);
  const goToStatus = () => {
    acw.forgetSaved(contactId);
    router.dismissTo('/');
  };
  return (
    <ScrollView testID="acw-saved" contentContainerStyle={styles.centered}>
      <EmptyState
        title={title}
        description={
          saved.status === 'changing'
            ? t('acw.saved.changing')
            : saved.status === 'set'
              ? t('acw.saved.set', { status })
              : saved.status === 'failed'
                ? t('acw.saved.failed', { status })
                : current
                  ? t('acw.saved.unchanged', { status: current })
                  : t('acw.saved.unchangedUnknown')
        }
      >
        {saved.status === 'changing' ? <ActivityIndicator color={colors.accent} /> : null}
        {saved.callbackAt !== null ? (
          <Text
            testID="acw-saved-callback"
            style={[styles.meta, styles.center, { color: colors.textDefault }]}
          >
            {t(saved.callbackEarlier ? 'acw.saved.callbackEarlier' : 'acw.saved.callback', {
              date: formatDayTime(saved.callbackAt, i18n.language),
            })}
          </Text>
        ) : null}
        <Button testID="acw-go-to-status" label={t('acw.saved.goToStatus')} onPress={goToStatus} />
      </EmptyState>
    </ScrollView>
  );
}

/**
 * The contact no longer waits for a result. What was typed is shown (selectable) instead of being
 * dropped without a word; the agent closes it.
 */
function GoneView({ entry }: { entry: AcwEntry }) {
  const { t, i18n } = useTranslation();
  const colors = useThemeColors();
  const notes = entry.notes.trim();
  const close = () => {
    acw.dismiss(entry.acw.contactId);
    if (router.canGoBack()) router.back();
    else router.replace('/');
  };
  return (
    <SafeAreaView edges={['left', 'right', 'bottom']} style={styles.flex}>
      <ScrollView testID="acw-gone" contentContainerStyle={styles.content}>
        <Notice tone="warning" announcement={t('acw.gone.title')}>
          <Text style={styles.strong}>{t('acw.gone.title')}</Text>
          {'\n'}
          {t('acw.gone.body')}
        </Notice>
        {notes ? (
          <View style={styles.block}>
            <Text accessibilityRole="header" style={[styles.heading, { color: colors.textStrong }]}>
              {t('acw.gone.notesHeading')}
            </Text>
            <Text style={[styles.caption, { color: colors.textMuted }]}>
              {t('acw.gone.notesHint')}
            </Text>
            <Text
              testID="acw-gone-notes"
              selectable
              style={[
                styles.goneNotes,
                {
                  color: colors.textStrong,
                  backgroundColor: colors.surfaceSunken,
                  borderColor: colors.borderSubtle,
                },
              ]}
            >
              {entry.notes}
            </Text>
          </View>
        ) : null}
        {entry.scheduled ? (
          <Text style={[styles.meta, { color: colors.textDefault }]}>
            {t('acw.gone.callbackKept', {
              date: formatDayTime(entry.scheduled.scheduledAt, i18n.language),
            })}
          </Text>
        ) : null}
        <Button
          testID="acw-gone-close"
          label={t('acw.gone.close')}
          variant="tonal"
          onPress={close}
        />
      </ScrollView>
    </SafeAreaView>
  );
}

function MissingView({ state }: { state: 'loading' | 'failed' | 'missing' }) {
  const { t } = useTranslation();
  const colors = useThemeColors();
  return (
    <ScrollView testID="acw-missing" contentContainerStyle={styles.centered}>
      {state === 'failed' ? (
        // S3: the first read of the list failed; never an endless spinner.
        <EmptyState
          title={t('acw.missing.failedTitle')}
          description={t('acw.missing.failedDescription')}
        >
          <Button
            testID="acw-missing-retry"
            label={t('acw.missing.retry')}
            onPress={() => acw.refresh()}
          />
        </EmptyState>
      ) : state === 'loading' ? (
        <View accessible accessibilityLiveRegion="polite" style={styles.loading}>
          <ActivityIndicator color={colors.accent} />
          <Text style={[styles.meta, styles.center, { color: colors.textDefault }]}>
            {t('acw.missing.loading')}
          </Text>
        </View>
      ) : (
        <EmptyState title={t('acw.missing.title')} description={t('acw.missing.description')}>
          <Button
            testID="acw-missing-back"
            label={t('acw.missing.back')}
            variant="tonal"
            onPress={() => router.dismissTo('/')}
          />
        </EmptyState>
      )}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  flex: {
    flex: 1,
  },
  content: {
    padding: space[4],
    paddingBottom: space[8],
    gap: space[6],
    width: '100%',
    maxWidth: 560,
    alignSelf: 'center',
  },
  centered: {
    flexGrow: 1,
    justifyContent: 'center',
    padding: space[4],
  },
  header: {
    gap: space[1],
  },
  caller: {
    ...type.title,
  },
  meta: {
    ...type.body,
  },
  center: {
    textAlign: 'center',
  },
  loading: {
    alignItems: 'center',
    gap: space[3],
  },
  block: {
    gap: space[3],
  },
  heading: {
    ...type.heading,
  },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    minHeight: 56,
  },
  fieldError: {
    ...type.caption,
  },
  notes: {
    minHeight: 120,
    paddingTop: space[3],
  },
  footer: {
    borderTopWidth: StyleSheet.hairlineWidth,
    paddingTop: space[4],
  },
  caption: {
    ...type.caption,
  },
  strong: {
    fontWeight: '600',
  },
  goneNotes: {
    ...type.body,
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: radius.md,
    padding: space[3],
  },
});
