import { HttpErrorResponse } from '@angular/common/http';
import de from '../../../../../public/i18n/de.json';
import en from '../../../../../public/i18n/en.json';
import pl from '../../../../../public/i18n/pl.json';
import uk from '../../../../../public/i18n/uk.json';
import { transferErrorMessage } from './transfer-error-message';

const err = (status: number, error?: unknown) => new HttpErrorResponse({ status, error });
const key = (name: string) => `agent.softphone.errors.transfer.${name}`;

describe('transferErrorMessage', () => {
  it('translates TARGET_UNAVAILABLE, sent as `error` (BE-433)', () => {
    expect(
      transferErrorMessage('AGENT', err(409, { error: 'TARGET_UNAVAILABLE', detail: 'pl' })),
    ).toEqual({ severity: 'warning', key: key('targetUnavailable') });
  });

  it.each([
    ['NO_DIAL_TARGET', 'targetNoDevice'],
    ['TRANSFER_TO_MOBILE_UNSUPPORTED', 'targetOnMobile'],
  ])('translates the code %s', (code, name) => {
    expect(transferErrorMessage('AGENT', err(409, { code, detail: 'pl' }))).toEqual({
      severity: 'warning',
      key: key(name),
    });
  });

  it.each([
    ['AGENT', 'agentUnavailable'],
    ['QUEUE', 'queueUnavailable'],
    ['PHONE', 'phoneFailed'],
  ] as const)('words a 404 for %s instead of showing the internal detail', (target, name) => {
    expect(transferErrorMessage(target, err(404, { detail: 'queueId=1' }))).toEqual({
      severity: 'warning',
      key: key(name),
    });
  });

  it('explains the number format when the backend rejects phoneNumber', () => {
    const body = { detail: 'pl', errors: { phoneNumber: 'phoneNumber must be in E.164 format' } };
    expect(transferErrorMessage('PHONE', err(422, body))).toEqual({
      severity: 'warning',
      key: key('invalidPhone'),
    });
  });

  it('shows the server detail of a refusal, without the trailing id', () => {
    const detail = 'Agent nie jest właścicielem kontaktu: 00000000-0000-0000-0000-000000000001';
    expect(transferErrorMessage('QUEUE', err(409, { detail }))).toEqual({
      severity: 'warning',
      text: 'Agent nie jest właścicielem kontaktu',
    });
  });

  it.each([
    [0, 'network'],
    [502, 'server'],
    [422, 'generic'],
  ])('falls back to own copy for status %i', (status, name) => {
    expect(transferErrorMessage('PHONE', err(status))).toMatchObject({ key: key(name) });
  });

  it('stays quiet on 401, which the auth flow handles', () => {
    expect(transferErrorMessage('PHONE', err(401))).toBeNull();
  });

  it('has the same keys in all four languages', () => {
    const keys = (i18n: typeof pl) => [
      ...Object.keys(i18n.agent.softphone.errors.answer),
      ...Object.keys(i18n.agent.softphone.errors.transfer),
    ];
    for (const other of [en, de, uk]) expect(keys(other)).toEqual(keys(pl));
  });
});
