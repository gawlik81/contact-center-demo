import { HttpErrorResponse } from '@angular/common/http';
import de from '../../../../../public/i18n/de.json';
import en from '../../../../../public/i18n/en.json';
import pl from '../../../../../public/i18n/pl.json';
import uk from '../../../../../public/i18n/uk.json';
import { CallAction, callActionErrorMessage } from './call-action-error-message';

const ACTIONS: CallAction[] = [
  'hangup',
  'reject',
  'hold',
  'resume',
  'mute',
  'unmute',
  'bridge',
  'consultCancel',
  'consultLeft',
];

describe('callActionErrorMessage', () => {
  const error = (status: number) => new HttpErrorResponse({ status });

  it('tells a refusal from an unconfirmed result', () => {
    expect(callActionErrorMessage('hold', error(404))).toEqual({
      severity: 'warning',
      key: 'agent.softphone.errors.action.hold',
    });
    for (const status of [0, 502]) {
      expect(callActionErrorMessage('hold', error(status))).toEqual({
        severity: 'error',
        key: 'agent.softphone.errors.action.holdUnconfirmed',
      });
    }
  });

  it('is silent for 401', () => {
    expect(callActionErrorMessage('hangup', error(401))).toBeNull();
  });

  it.each(Object.entries({ pl, en, de, uk }))('has copy for every key in %s', (_lang, file) => {
    const copy = file.agent.softphone.errors.action as Record<string, string>;
    for (const action of ACTIONS) {
      for (const status of [0, 409]) {
        const key = callActionErrorMessage(action, error(status))!.key.split('.').pop()!;
        expect(copy[key], key).toBeTruthy();
      }
    }
    expect(file.agent.softphone.errors.tokenRefresh).toBeTruthy();
  });
});
