import { InvalidResponseError, createHttpClient } from '@/services/api';
import {
  getContactHistory,
  getCustomer,
  isCustomerId,
  normalizeSearchQuery,
  parseContactChannel,
  parseContactHistoryEntry,
  parseContactHistoryPage,
  parseContactStatus,
  parseCustomer,
  parseCustomerList,
  searchCustomers,
} from '@/services/customers';

import { FakeServer, ok } from '../../support/fake-server';
import {
  CUSTOMER_ID,
  contactBody,
  customerBody,
  historyBody,
  queryOf,
  searchBody,
} from '../../support/customers';

const client = (server: FakeServer) =>
  createHttpClient({ baseUrl: 'http://localhost:8080', fetch: server.fetch });

describe('normalizeSearchQuery', () => {
  it.each([
    ['  Kowal  ', 'Kowal'],
    ['Jan \t  Kowalski', 'Jan Kowalski'],
    ['+48 000-000 000', '+48000000000'],
    ['(012) 000.000', '012000000'],
    // International 00 prefix: the backend stores E.164.
    ['0048 000 000 000', '+48000000000'],
    ['00 48 (0) 000', '+480000'],
    ['jan.kowalski@example.test', 'jan.kowalski@example.test'],
    // Stored as entered and compared case-sensitively by the backend: never lowercased here.
    ['Jan.Kowalski@Example.test', 'Jan.Kowalski@Example.test'],
    ['   ', ''],
    ['x'.repeat(150), 'x'.repeat(100)],
    // Cut by code points: the emoji at the limit stays whole.
    ['a'.repeat(99) + '\u{1F600}b', 'a'.repeat(99) + '\u{1F600}'],
    // Lone surrogates (a broken paste) are dropped.
    ['Ko\uD83Dwal', 'Kowal'],
    ['\uDE00Kowal\uD83D', 'Kowal'],
  ])('%p -> %p', (input, expected) => {
    expect(normalizeSearchQuery(input)).toBe(expected);
  });

  it('always gives a phrase encodeURIComponent accepts', () => {
    const inputs = ['\uD800', 'x\uDFFFy', 'a'.repeat(99) + '\u{1F600}', '\uD83D\uD83D\uDE00'];
    for (const input of inputs) {
      const phrase = normalizeSearchQuery(input);
      expect(() => encodeURIComponent(phrase)).not.toThrow();
      expect(phrase.length).toBeLessThanOrEqual(2 * 100);
    }
  });
});

describe('isCustomerId', () => {
  it('accepts UUIDs only', () => {
    expect(isCustomerId(CUSTOMER_ID)).toBe(true);
    expect(isCustomerId(CUSTOMER_ID.toUpperCase())).toBe(true);
    expect(isCustomerId('mock-1')).toBe(false);
    expect(isCustomerId('../users/me')).toBe(false);
    expect(isCustomerId('')).toBe(false);
  });
});

describe('parsing', () => {
  it('keeps only the card fields of a customer and fills the omitted ones with null', () => {
    const customer = parseCustomer({
      ...customerBody({ firstName: undefined, externalId: undefined, lastContactAt: undefined }),
      tenantId: '11111111-2222-4333-8444-555555555555',
      gdprConsent: { consent_given: true },
      customFields: { vip: true },
      deleted: false,
    });

    expect(customer).toEqual({
      customerId: CUSTOMER_ID,
      firstName: null,
      lastName: 'Kowalski',
      externalId: null,
      phones: ['+48000000000'],
      emails: ['jan.kowalski@example.test'],
      lastContactAt: null,
    });
  });

  it('tolerates wrong types instead of failing', () => {
    expect(
      parseCustomer(
        customerBody({
          firstName: 42,
          phone: '+48000000000',
          email: [null, ' ', 'a@example.test'],
        }),
      ),
    ).toMatchObject({ firstName: null, phones: [], emails: ['a@example.test'] });
    expect(parseCustomer({ firstName: 'Jan' })).toBeNull();
    expect(parseCustomer(null)).toBeNull();
  });

  it('skips list elements without an id and repeats of one id', () => {
    const list = parseCustomerList(
      searchBody([customerBody(), { firstName: 'Bez Id' }, customerBody({ firstName: 'Again' })]),
    );

    expect(list?.map((c) => c.firstName)).toEqual(['Jan']);
    expect(parseCustomerList({ items: [] })).toBeNull();
  });

  it('maps unknown channels and statuses to OTHER without crashing', () => {
    expect(parseContactChannel('PHONE')).toBe('PHONE');
    expect(parseContactChannel('SOCIAL_WHATSAPP')).toBe('SOCIAL_WHATSAPP');
    expect(parseContactChannel('SOCIAL_TIKTOK')).toBe('SOCIAL');
    expect(parseContactChannel('VIDEO')).toBe('OTHER');
    expect(parseContactChannel(null)).toBe('OTHER');
    expect(parseContactStatus('NOT_REACHED')).toBe('NOT_REACHED');
    expect(parseContactStatus('ESCALATED')).toBe('OTHER');

    const entry = parseContactHistoryEntry(
      contactBody({ channel: 'HOLOGRAM', status: 'TELEPORTED', direction: 'SIDEWAYS' }),
    );
    expect(entry).toMatchObject({ channel: 'OTHER', status: 'OTHER', direction: null });
  });

  it('keeps only what the card shows of a contact', () => {
    const entry = parseContactHistoryEntry(
      contactBody({
        contactId: 'c-1',
        recordingUrl: 'https://storage.example.test/rec.wav',
        channelMetadata: { callSid: 'CA-fake' },
        notes: '  Oddzwonić  ',
        durationSeconds: -5,
      }),
    );

    expect(entry).toEqual({
      contactId: 'c-1',
      channel: 'PHONE',
      direction: 'INBOUND',
      status: 'COMPLETED',
      startedAt: '2026-11-04T10:15:32Z',
      endedAt: '2026-11-04T10:20:32Z',
      durationSeconds: null,
      agentName: 'Anna Agent',
      dispositionCode: 'RESOLVED',
      dispositionLabel: null,
      notes: 'Oddzwonić',
    });
  });

  it('reads the end of the history from `last`, else from a short page', () => {
    expect(parseContactHistoryPage(historyBody([contactBody()], 0, 1, 3), 1)?.last).toBe(false);
    expect(parseContactHistoryPage(historyBody([contactBody()], 2, 1, 3), 1)?.last).toBe(true);
    expect(parseContactHistoryPage({ content: [contactBody()] }, 2)).toMatchObject({
      last: true,
      totalElements: null,
    });
    expect(parseContactHistoryPage({ content: [contactBody()] }, 1)?.last).toBe(false);
    expect(parseContactHistoryPage({ content: [], last: false }, 20)?.last).toBe(true);
    expect(parseContactHistoryPage([], 20)).toBeNull();
  });
});

describe('API calls', () => {
  it('searches with q and size, and keeps the phrase out of the path', async () => {
    const server = new FakeServer().on('GET /api/customers', ok(searchBody([customerBody()])));

    await expect(searchCustomers(client(server), 'Kowal')).resolves.toHaveLength(1);

    const [request] = server.calls('GET /api/customers');
    expect(queryOf(request!.url)).toEqual({ q: 'Kowal', size: '20' });
  });

  it('sends a raw phrase normalized (no lone surrogate reaches the URL) and caps size at 100', async () => {
    const server = new FakeServer().on('GET /api/customers', ok(searchBody([])));

    await expect(searchCustomers(client(server), ' Kowal\uD83D ', { size: 500 })).resolves.toEqual(
      [],
    );

    const [request] = server.calls('GET /api/customers');
    expect(queryOf(request!.url)).toEqual({ q: 'Kowal', size: '100' });
  });

  it('never sends a phrase shorter than the minimum (a blank q lists every customer)', async () => {
    const server = new FakeServer();

    await expect(searchCustomers(client(server), ' K ')).rejects.toBeInstanceOf(RangeError);
    expect(server.requests).toHaveLength(0);
  });

  it('turns an unreadable body into an InvalidResponseError', async () => {
    const server = new FakeServer()
      .on('GET /api/customers', ok({ unexpected: true }))
      .on(`GET /api/customers/${CUSTOMER_ID}`, ok({ firstName: 'Jan' }))
      .on(`GET /api/contacts/customer/${CUSTOMER_ID}`, ok('nope'));

    await expect(searchCustomers(client(server), 'Kowal')).rejects.toBeInstanceOf(
      InvalidResponseError,
    );
    await expect(getCustomer(client(server), CUSTOMER_ID)).rejects.toBeInstanceOf(
      InvalidResponseError,
    );
    await expect(getContactHistory(client(server), CUSTOMER_ID, 0)).rejects.toBeInstanceOf(
      InvalidResponseError,
    );
  });

  it('asks for a history page with page and size', async () => {
    const server = new FakeServer().on(
      `GET /api/contacts/customer/${CUSTOMER_ID}`,
      ok(historyBody([contactBody()], 2, 5, 11)),
    );

    await expect(getContactHistory(client(server), CUSTOMER_ID, 2, { size: 5 })).resolves.toEqual(
      expect.objectContaining({ last: true, totalElements: 11 }),
    );
    expect(queryOf(server.requests[0]!.url)).toEqual({ page: '2', size: '5' });
  });
});
