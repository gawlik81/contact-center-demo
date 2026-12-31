import { exists, list, read } from '../support/sdk-patch-files';

// The incoming call ringer is a patch of the Twilio Voice SDK (patches/, ADR-24, R36-16). Without
// it the app builds and runs, but the phone does not ring, so these checks guard the wiring.
const SDK = '@twilio/voice-react-native-sdk';
const JAVA = `node_modules/${SDK}/android/src/main/java/com/twiliovoicereactnative`;
const manifest = JSON.parse(read('package.json'));
const version: string = manifest.dependencies[SDK];

describe('Twilio Voice SDK patch', () => {
  it('pins an exact SDK version that matches the patch and the installed package', () => {
    expect(version).toMatch(/^\d+\.\d+\.\d+$/);
    expect(list('patches')).toContain(`@twilio+voice-react-native-sdk+${version}.patch`);
    expect(JSON.parse(read(`node_modules/${SDK}/package.json`)).version).toBe(version);
  });

  it('applies the patch on install and fails the install when it does not apply', () => {
    expect(manifest.scripts.postinstall).toBe('patch-package --error-on-fail --error-on-warn');
  });

  it('is applied to the installed SDK', () => {
    expect(read(`${JAVA}/VoiceService.java`)).toContain('IncomingCallRinger.start(');
    expect(read(`${JAVA}/VoiceService.java`)).not.toContain('SoundTable.INCOMING');
    expect(exists(`${JAVA}/IncomingCallRinger.java`)).toBe(true);
  });

  /** The source of one method: from its signature to the next member at the same depth. */
  const method = (file: string, signature: string) => {
    const source = read(`${JAVA}/${file}`);
    const from = source.indexOf(signature);
    expect(from).toBeGreaterThanOrEqual(0);
    const next = source
      .slice(from + signature.length)
      .search(/\n {2}(?:@|private |public |static )/);
    return source.slice(from, next < 0 ? undefined : from + signature.length + next);
  };

  it.each([
    ['CallListenerProxy.java', 'public void onConnectFailure(', 'IncomingCallRinger.stop(uuid)'],
    ['CallListenerProxy.java', 'public void onConnected(', 'IncomingCallRinger.stop(uuid)'],
    ['CallListenerProxy.java', 'public void onDisconnected(', 'IncomingCallRinger.stop(uuid)'],
    ['VoiceService.java', 'public void onDestroy()', 'IncomingCallRinger.stopAll()'],
    ['VoiceService.java', 'private void acceptCall(', 'IncomingCallRinger.stopAll()'],
    ['VoiceService.java', 'private void rejectCall(', 'IncomingCallRinger.stop('],
    ['VoiceService.java', 'private void cancelCall(', 'IncomingCallRinger.stop('],
    ['VoiceService.java', 'private void cancelActiveCallNotification(', 'IncomingCallRinger.stop('],
  ])('stops the ringer in %s %s', (file, signature, stop) => {
    expect(method(file, signature)).toContain(stop);
  });

  it('stops the ringer for an orphan action and a swiped away notification', () => {
    const service = read(`${JAVA}/VoiceService.java`);

    expect(service).toContain('IncomingCallRinger.stop(messageUUID)');
    expect(service).toMatch(
      /case ACTION_DISMISS_INCOMING_CALL_NOTIFICATION:\s+IncomingCallRinger\.stop\(/,
    );
    expect(read(`${JAVA}/NotificationUtility.java`)).toContain('.setDeleteIntent(piDismissIntent)');
  });
});
