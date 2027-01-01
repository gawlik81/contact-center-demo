import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import {
  mapAdHocCallError,
  mapManualCallError,
  parseRetryAfterSeconds,
} from './manual-call-error.util';

function http(
  status: number,
  body: unknown = null,
  headers: Record<string, string> = {},
): HttpErrorResponse {
  return new HttpErrorResponse({ status, error: body, headers: new HttpHeaders(headers) });
}

describe('parseRetryAfterSeconds (FE-181 b)', () => {
  it.each([
    ['2', 2],
    ['7', 7],
    [' 5 ', 5],
    ['30', 30],
    ['31', 30],
    ['99999', 30],
  ])('parses integer seconds %j -> %d (clamped to 30)', (input, expected) => {
    expect(parseRetryAfterSeconds(input)).toBe(expected);
  });

  it.each([
    [null],
    [undefined],
    [''],
    ['0'],
    ['-3'],
    ['1.5'],
    ['abc'],
    ['Wed, 21 Oct 2026 07:28:00 GMT'],
  ])('falls back to the 2 s default for %j', (input) => {
    expect(parseRetryAfterSeconds(input as string | null | undefined)).toBe(2);
  });
});

describe('mapManualCallError (FE-181 b)', () => {
  it('non-HTTP errors are generic', () => {
    const r = mapManualCallError(new Error('boom'));
    expect(r).toMatchObject({ kind: 'GENERIC', messageKey: 'agent.manualCampaign.callError' });
    expect(r.refreshRecords).toBe(false);
  });

  it('0 -> network', () => {
    expect(mapManualCallError(http(0))).toMatchObject({
      kind: 'NETWORK',
      messageKey: 'common.errorNetwork',
      level: 'error',
    });
  });

  it('401 -> no message (handled by auth)', () => {
    expect(mapManualCallError(http(401))).toMatchObject({ kind: 'UNAUTHORIZED', messageKey: null });
  });

  it('403 -> forbidden', () => {
    expect(mapManualCallError(http(403))).toMatchObject({
      kind: 'FORBIDDEN',
      messageKey: 'common.errorForbidden',
    });
  });

  it('404 -> record not found', () => {
    expect(mapManualCallError(http(404))).toMatchObject({
      kind: 'NOT_FOUND',
      messageKey: 'agent.manualCampaign.callRecordNotFound',
    });
  });

  it('409 AGENT_BUSY -> warning, no refresh', () => {
    expect(mapManualCallError(http(409, { error: 'AGENT_BUSY' }))).toMatchObject({
      kind: 'AGENT_BUSY',
      messageKey: 'agent.manualCampaign.callAgentBusy',
      level: 'warning',
      refreshRecords: false,
    });
  });

  it('409 RECORD_UNAVAILABLE -> warning + refresh', () => {
    expect(mapManualCallError(http(409, { error: 'RECORD_UNAVAILABLE' }))).toMatchObject({
      kind: 'RECORD_UNAVAILABLE',
      messageKey: 'agent.manualCampaign.callRecordUnavailable',
      level: 'warning',
      refreshRecords: true,
    });
  });

  it('other 409 uses server text, preferring message over detail, skipping an empty message', () => {
    expect(mapManualCallError(http(409, { message: 'Taken', detail: 'D' })).text).toBe('Taken');
    expect(mapManualCallError(http(409, { message: '', detail: 'Detail only' })).text).toBe(
      'Detail only',
    );
    expect(mapManualCallError(http(409, {}))).toMatchObject({ kind: 'CONFLICT', text: null });
  });

  it('503 AGENT_LOCK_TIMEOUT -> system busy with Retry-After seconds (default 2, clamped 30)', () => {
    const body = { error: 'AGENT_LOCK_TIMEOUT' };
    expect(mapManualCallError(http(503, body, { 'Retry-After': '5' }))).toMatchObject({
      kind: 'SYSTEM_BUSY',
      messageKey: 'agent.manualCampaign.callSystemBusy',
      level: 'warning',
      retryAfterSeconds: 5,
      refreshRecords: false,
    });
    expect(mapManualCallError(http(503, body)).retryAfterSeconds).toBe(2);
    expect(mapManualCallError(http(503, body, { 'Retry-After': '600' })).retryAfterSeconds).toBe(
      30,
    );
  });

  // FE-181 d: a gateway 503 (HTML, no problem+json) is deliberately NOT told apart from a backend
  // 503 without a code: a proxy can answer 503 after forwarding the request, so "nothing was
  // dialed" cannot be proven. Both stay "outcome unknown" and never invite an immediate retry.
  it('503 without AGENT_LOCK_TIMEOUT (proxy HTML or unknown code) -> outcome unknown + refresh', () => {
    const proxy = http(503, '<html><body>503 Service Unavailable</body></html>', {
      'Content-Type': 'text/html',
    });
    const backend = http(
      503,
      { error: 'SOMETHING_ELSE' },
      { 'Content-Type': 'application/problem+json' },
    );
    for (const err of [proxy, backend]) {
      const r = mapManualCallError(err);
      expect(r).toMatchObject({
        kind: 'OUTCOME_UNKNOWN',
        messageKey: 'agent.manualCampaign.callOutcomeUnknown',
        retryAfterSeconds: null,
        refreshRecords: true,
      });
    }
  });

  it('other 5xx -> outcome unknown + refresh; other 4xx -> generic', () => {
    expect(mapManualCallError(http(500))).toMatchObject({
      kind: 'OUTCOME_UNKNOWN',
      refreshRecords: true,
    });
    expect(mapManualCallError(http(400))).toMatchObject({
      kind: 'GENERIC',
      messageKey: 'agent.manualCampaign.callError',
    });
  });
});

describe('codes of BE-360 (FE-225)', () => {
  it.each([
    [{ error: 'AGENT_BUSY' }, 'AGENT_BUSY', 'agent.manualCampaign.callAgentBusy'],
    [{ error: 'AGENT_LEG_FAILED' }, 'AGENT_LEG_FAILED', 'agent.manualCampaign.callAgentLegFailed'],
    [{ code: 'NO_DIAL_TARGET' }, 'NO_DIAL_TARGET', 'agent.softphone.errors.answer.noDialTarget'],
  ])('%o maps to its own copy, without server text', (body, kind, messageKey) => {
    const err = http(409, { ...body, detail: 'tekst serwera' });
    for (const map of [mapManualCallError, mapAdHocCallError]) {
      expect(map(err)).toMatchObject({ kind, messageKey, text: null });
    }
  });

  it.each([
    [404, {}, 'agent.customers.callCustomerNotFound'],
    [502, { code: 'CALL_OUTCOME_UNKNOWN' }, 'agent.customers.callOutcomeUnknown'],
    [400, {}, 'agent.customers.callError'],
    [409, { error: 'OTHER' }, 'agent.customers.callError'],
  ])('ad hoc call: %i has copy without a campaign record', (code, body, messageKey) => {
    expect(mapAdHocCallError(http(code, body))).toMatchObject({
      messageKey,
      refreshRecords: false,
    });
  });

  it('says nothing for an incomplete MFA 403, which ends the session itself', () => {
    expect(mapManualCallError(http(403, { code: 'MFA_REQUIRED' })).messageKey).toBeNull();
  });
});

describe('ad hoc call copy', () => {
  it('never carries the server text of a 409', () => {
    const err = http(409, { message: 'tekst serwera' });
    expect(mapAdHocCallError(err)).toMatchObject({
      messageKey: 'agent.customers.callError',
      text: null,
    });
  });

  it('treats a lost connection as an unknown outcome', () => {
    expect(mapAdHocCallError(http(0)).messageKey).toBe('agent.customers.callOutcomeUnknown');
  });
});
