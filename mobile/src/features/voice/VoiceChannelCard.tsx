import { useTranslation } from 'react-i18next';
import { ActivityIndicator, StyleSheet, Text, View } from 'react-native';

import { Button, Notice, Section, radius, space, type, useThemeColors } from '@/shared/ui';

import { canTakeCalls, type CallPermissions } from './call-permissions';
import { useVoice, voiceRegistration } from './use-voice';
import type { SwitchError, VoiceProblem, VoiceSnapshot } from './voice-registration-store';

const PROBLEM_TEXT = {
  pushNotConfigured: 'voice.problem.pushNotConfigured',
  telephonyNotConfigured: 'voice.problem.telephonyNotConfigured',
  appDisabled: 'errors.mobileAppDisabled',
  roleNotAllowed: 'auth.notice.mobileRoleNotAllowed',
  forbidden: 'voice.problem.forbidden',
  unavailable: 'voice.problem.unavailable',
  deviceRefused: 'voice.problem.deviceRefused',
  failed: 'voice.problem.failed',
} as const satisfies Record<VoiceProblem, string>;

const SWITCH_ERROR_TEXT = {
  callInProgress: 'voice.switchError.callInProgress',
  noDevice: 'voice.switchError.noDevice',
  busy: 'voice.switchError.busy',
  permissions: 'voice.switchError.permissions',
  failed: 'voice.switchError.failed',
} as const satisfies Record<SwitchError, string>;

/** Problems the agent cannot fix by trying again (the session signs out with its own message). */
const NO_RETRY: readonly VoiceProblem[] = ['appDisabled', 'roleNotAllowed'];

/**
 * "Rozmowy" on the Status tab (MOB-010): where the calls go (this phone or the browser) and the one
 * action that changes it, or what stops the phone from ringing and what to do about it. The
 * server's channel (GET voice-endpoint) is the truth; nothing shows as switched before it said so.
 * Nothing renders without a session.
 */
export function VoiceChannelCard() {
  const { t } = useTranslation();
  const voice = useVoice();
  if (voice.registration === 'idle') return null;
  return (
    <Section title={t('voice.heading')} testID="voice-channel">
      <VoiceChannelBody voice={voice} />
    </Section>
  );
}

function VoiceChannelBody({ voice }: { voice: VoiceSnapshot }) {
  const { t } = useTranslation();
  const { registration, problem, endpoint, switching, switchError, permissions } = voice;

  if (registration === 'blocked' || registration === 'retrying') {
    const key = PROBLEM_TEXT[problem ?? 'failed'];
    const canRetry = problem === null || !NO_RETRY.includes(problem);
    return (
      <>
        <Notice
          tone={registration === 'retrying' ? 'neutral' : 'warning'}
          testID="voice-problem"
          announcement={t(key)}
        >
          {t(key)}
        </Notice>
        {canRetry ? (
          <Button
            testID="voice-retry"
            label={t(registration === 'retrying' ? 'voice.retryNow' : 'voice.retry')}
            variant="tonal"
            onPress={() => voiceRegistration.retry()}
          />
        ) : null}
      </>
    );
  }

  if (registration === 'registering' || endpoint === null) {
    return (
      <Progress text={t(registration === 'registering' ? 'voice.preparing' : 'voice.checking')} />
    );
  }

  const missing = permissions !== null && !canTakeCalls(permissions);
  return (
    <>
      {endpoint === 'MOBILE' ? (
        <>
          <ChannelLine live text={t('voice.onPhone')} />
          {missing ? <PermissionWarning permissions={permissions} /> : null}
          <Button
            testID="voice-use-web"
            label={t('voice.useWeb')}
            variant="text"
            busy={switching === 'WEB'}
            disabled={switching !== null}
            onPress={() => void voiceRegistration.useWeb()}
          />
        </>
      ) : (
        <>
          <ChannelLine live={false} text={t('voice.onWeb')} />
          {missing && switchError !== 'permissions' ? (
            <PermissionWarning permissions={permissions} />
          ) : null}
          <Button
            testID="voice-take-calls"
            label={t('voice.takeCalls')}
            variant="tonal"
            accessibilityHint={t('voice.takeCallsHint')}
            busy={switching === 'MOBILE'}
            disabled={switching !== null}
            onPress={() => void voiceRegistration.takeCalls()}
          />
        </>
      )}
      {switchError !== null ? (
        <SwitchErrorNotice error={switchError} permissions={permissions} />
      ) : null}
    </>
  );
}

/** Where the calls go, in one quiet line: a still dot (green on this phone) and the sentence. */
function ChannelLine({ live, text }: { live: boolean; text: string }) {
  const colors = useThemeColors();
  return (
    <View testID="voice-endpoint" accessibilityLiveRegion="polite" style={styles.line}>
      <View
        importantForAccessibility="no"
        style={[styles.dot, { backgroundColor: live ? colors.connected : colors.textMuted }]}
      />
      <Text style={[styles.body, styles.lineText, { color: colors.textStrong }]}>{text}</Text>
    </View>
  );
}

function Progress({ text }: { text: string }) {
  const colors = useThemeColors();
  return (
    <View testID="voice-preparing" accessibilityLiveRegion="polite" style={styles.line}>
      <ActivityIndicator size="small" color={colors.textMuted} />
      <Text style={[styles.body, styles.lineText, { color: colors.textDefault }]}>{text}</Text>
    </View>
  );
}

/**
 * Microphone or notifications missing: the phone would not ring (the SDK skips the call). One
 * action: ask again, or the system settings once Android stopped asking.
 */
function PermissionWarning({ permissions }: { permissions: CallPermissions | null }) {
  const { t } = useTranslation();
  const blocked = isBlocked(permissions);
  return (
    <View style={styles.group}>
      <Notice
        tone="warning"
        testID="voice-permissions"
        announcement={t(blocked ? 'voice.permissions.blocked' : 'voice.permissions.missing')}
      >
        {t(blocked ? 'voice.permissions.blocked' : 'voice.permissions.missing')}
      </Notice>
      <PermissionAction blocked={blocked} />
    </View>
  );
}

function SwitchErrorNotice({
  error,
  permissions,
}: {
  error: SwitchError;
  permissions: CallPermissions | null;
}) {
  const { t } = useTranslation();
  const blocked = error === 'permissions' && isBlocked(permissions);
  const key = blocked ? 'voice.permissions.blocked' : SWITCH_ERROR_TEXT[error];
  return (
    <View style={styles.group}>
      <Notice tone="danger" testID="voice-switch-error" announcement={t(key)}>
        {t(key)}
      </Notice>
      {error === 'permissions' ? <PermissionAction blocked={blocked} /> : null}
    </View>
  );
}

function PermissionAction({ blocked }: { blocked: boolean }) {
  const { t } = useTranslation();
  return blocked ? (
    <Button
      testID="voice-open-settings"
      label={t('voice.permissions.openSettings')}
      variant="tonal"
      onPress={() => voiceRegistration.openSettings()}
    />
  ) : (
    <Button
      testID="voice-allow"
      label={t('voice.permissions.allow')}
      variant="tonal"
      onPress={() => void voiceRegistration.requestPermissions()}
    />
  );
}

/** A required permission Android no longer asks for. */
function isBlocked(permissions: CallPermissions | null): boolean {
  return permissions?.microphone === 'blocked' || permissions?.notifications === 'blocked';
}

const styles = StyleSheet.create({
  group: {
    gap: space[3],
  },
  line: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    minHeight: 24,
  },
  dot: {
    width: 10,
    height: 10,
    borderRadius: radius.full,
  },
  lineText: {
    flex: 1,
  },
  body: {
    ...type.body,
  },
});
