import { createHttpClient } from '@/services/api';
import {
  SessionCleanup,
  SessionManager,
  voiceSessionLifecycle,
  type RefreshTokenStore,
} from '@/services/auth';
import { MockVoiceClient, VoiceSession } from '@/services/voice';
import { CustomerMemory } from '@/features/customers/customer-memory';

import { FakeServer, noContent, ok } from './fake-server';
import { accessToken, refreshToken } from './tokens';

/** Obviously fake customer data (the repository is public). */
export const CUSTOMER_ID = '0c0c0c0c-0000-4000-8000-000000000001';
export const OTHER_CUSTOMER_ID = '0c0c0c0c-0000-4000-8000-000000000002';

/** A `CustomerResponse` / `AgentCustomerResponse` body as the backend writes it. */
export function customerBody(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    customerId: CUSTOMER_ID,
    firstName: 'Jan',
    lastName: 'Kowalski',
    externalId: 'EXT-0001',
    phone: ['+48000000000'],
    email: ['jan.kowalski@example.test'],
    lastContactAt: '2026-11-04T10:20:32.999999999Z',
    ...overrides,
  };
}

/** `PagedResponse` of a search (`q` given): one page, `last` true. */
export function searchBody(customers: Record<string, unknown>[], size = 20) {
  return {
    content: customers,
    page: 0,
    size,
    totalElements: customers.length,
    totalPages: customers.length === 0 ? 0 : 1,
    first: true,
    last: true,
  };
}

let contactCounter = 0;

/** A `ContactResponse` of the history (ids unique per call unless given). */
export function contactBody(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  contactCounter++;
  return {
    contactId: `0d0d0d0d-0000-4000-8000-${String(contactCounter).padStart(12, '0')}`,
    tenantId: '11111111-2222-4333-8444-555555555555',
    customerId: CUSTOMER_ID,
    agentName: 'Anna Agent',
    channel: 'PHONE',
    direction: 'INBOUND',
    status: 'COMPLETED',
    remoteAddress: '+48000000000',
    startedAt: '2026-11-04T10:15:32Z',
    endedAt: '2026-11-04T10:20:32Z',
    durationSeconds: 300,
    dispositionCode: 'RESOLVED',
    createdAt: '2026-11-04T10:15:30Z',
    ...overrides,
  };
}

export function historyBody(
  contacts: Record<string, unknown>[],
  page: number,
  size: number,
  totalElements: number,
) {
  const totalPages = Math.ceil(totalElements / size);
  return {
    content: contacts,
    page,
    size,
    totalElements,
    totalPages,
    first: page === 0,
    last: page >= totalPages - 1 || totalPages === 0,
  };
}

/** Query parameters of a recorded request. */
export function queryOf(url: string): Record<string, string> {
  const query = url.split('?')[1] ?? '';
  return Object.fromEntries(
    query
      .split('&')
      .filter(Boolean)
      .map((pair) => pair.split('=').map(decodeURIComponent) as [string, string]),
  );
}

/** A promise settled from outside (a server answer the test releases). */
export function deferred<T>() {
  let resolve: (value: T) => void = () => undefined;
  let reject: (error: unknown) => void = () => undefined;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

class MemoryStore implements RefreshTokenStore {
  value: string | null = null;
  async load() {
    return this.value;
  }
  async save(token: string) {
    this.value = token;
  }
  async clear() {
    this.value = null;
  }
}

/**
 * A signed-in agent session against a FakeServer, with its own SessionCleanup and a
 * CustomerMemory registered on it the way the app registers `customerMemory` on `sessionCleanup`.
 */
export async function signedInCustomerSession() {
  const server = new FakeServer();
  const cleanup = new SessionCleanup();
  const memory = new CustomerMemory();
  cleanup.register(() => memory.clear());
  const manager = new SessionManager({
    http: createHttpClient({ baseUrl: 'http://localhost:8080', fetch: server.fetch }),
    store: new MemoryStore(),
    lifecycle: voiceSessionLifecycle(new VoiceSession(new MockVoiceClient())),
    cleanup,
  });
  server
    .once(
      'POST /api/auth/login',
      ok({ accessToken: accessToken(), refreshToken: refreshToken(), tokenType: 'Bearer' }),
    )
    .on('POST /api/auth/logout', noContent());
  await manager.signIn({
    tenantId: '11111111-2222-4333-8444-555555555555',
    email: 'anna.agent@example.test',
    password: 'Secret123',
  });
  return { server, cleanup, memory, manager, client: manager.client };
}
