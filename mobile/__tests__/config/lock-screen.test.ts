import type { ConfigContext, ExpoConfig } from 'expo/config';

import appConfig from '../../app.config';
import { read } from '../support/sdk-patch-files';

// Lock screen privacy (MOB-024, R36-06): only the call screen of the SDK patch shows above the
// keyguard. Which call it shows, and what of it, is tested by `npm run test:native`
// (CallScreenRulesTest); these checks guard the wiring that keeps the rest of the app behind the
// unlock.
const MAIN = 'node_modules/@twilio/voice-react-native-sdk/android/src/main';
const JAVA = `${MAIN}/java/com/twiliovoicereactnative`;
const LANGUAGES = ['values', 'values-pl', 'values-de', 'values-uk'];

describe('lock screen', () => {
  it('keeps the SDK from showing the app activity above the lock screen', () => {
    const config = appConfig({ config: {} } as ConfigContext) as ExpoConfig;
    const sdk = config.plugins?.find(
      (plugin) => Array.isArray(plugin) && plugin[0] === '@twilio/voice-react-native-sdk',
    ) as [string, Record<string, unknown>];

    expect(sdk[1].launcherWindowFlags).toBe(false);
  });

  it('declares the call screen as a private activity of its own that shows above the lock', () => {
    const activity = read(`${MAIN}/AndroidManifest.xml`)
      .split('<activity')
      .find((part: string) => part.includes('android:name=".CallScreenActivity"'));

    expect(activity).toContain('android:showWhenLocked="true"');
    expect(activity).toContain('android:exported="false"');
    expect(activity).toContain('android:taskAffinity=""');
    expect(activity).toContain('android:excludeFromRecents="true"');
    expect(activity).not.toContain('intent-filter');
  });

  it('opens the call screen from the incoming and ongoing call notifications', () => {
    const source = read(`${JAVA}/NotificationUtility.java`);
    const incoming = source.slice(
      source.indexOf('static Notification createIncomingCallNotification('),
      source.indexOf('static Notification createOutgoingCallNotificationWithLowImportance('),
    );

    expect(incoming).toContain('CallScreenActivity.class');
    expect(incoming).not.toContain('TrampolineActivity.class');
    expect(incoming).not.toContain('getMainActivityClass()),');
  });

  it('keeps the incoming call notification after a tap', () => {
    const source = read(`${JAVA}/NotificationUtility.java`);
    const incoming = source.slice(
      source.indexOf('static Notification createIncomingCallNotification('),
      source.indexOf('static Notification createCallAnsweredNotificationWithLowImportance('),
    );

    expect(incoming).toContain('.setAutoCancel(false)');
    expect(incoming).not.toContain('.setAutoCancel(true)');
  });

  it('names an incoming or ongoing call by the masked label only, never the caller id', () => {
    const source = read(`${JAVA}/NotificationUtility.java`);

    expect(source).toContain('CallScreenRules.maskedLabel(');
    expect(source).toContain('R.string.cc_call_unknown_caller');
    expect(source).not.toContain('getFrom(');
  });

  it('declares no other activity that shows above the lock screen', () => {
    const manifest = read(`${MAIN}/AndroidManifest.xml`);

    expect(manifest.match(/android:showWhenLocked="true"/g)).toHaveLength(1);
    expect(manifest).not.toContain('TrampolineActivity');
  });

  it('shows no caller data but the masked label on the call screen', () => {
    const source = read(`${JAVA}/CallScreenActivity.java`);

    expect(source).not.toMatch(/getFrom\(|getTo\(|getCallRecipient|getNotificationDisplayName/);
    expect(source).toContain('CallScreenRules.maskedLabel(');
    expect(source.match(/parameters\.get\(/g)).toHaveLength(1);
  });

  it('has the same texts in every language of the app', () => {
    const names = (folder: string) =>
      [...read(`${MAIN}/res/${folder}/cc_call_strings.xml`).matchAll(/name="([^"]+)"/g)].map(
        (match: RegExpMatchArray) => match[1],
      );

    for (const folder of LANGUAGES) expect(names(folder)).toEqual(names('values'));
  });
});
