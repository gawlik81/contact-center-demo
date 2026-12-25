import { FakeStompServer, FakeStompSocket } from './fake-stomp';

/** `user_id` of the test access tokens (support/tokens). */
export const TOKEN_USER_ID = '7d3f4a2e-0000-4000-8000-000000000001';

/** `GET /api/users/me` of the signed-in test agent (profile + status). */
export const ME = {
  id: TOKEN_USER_ID,
  firstName: 'Anna',
  lastName: 'Nowak',
  status: 'BREAK',
  statusSince: '2026-12-24T09:00:00Z',
};

/**
 * Replaces the global WebSocket (React Native's, which the app's live client uses) with fake
 * STOMP sockets for one test; returns the server side and a restore function.
 */
export function installFakeWebSocket(): { server: FakeStompServer; restore: () => void } {
  const server = new FakeStompServer();
  const original = globalThis.WebSocket;
  function FakeWebSocket(url: string): FakeStompSocket {
    return server.factory(url) as FakeStompSocket;
  }
  globalThis.WebSocket = FakeWebSocket as unknown as typeof WebSocket;
  return {
    server,
    restore: () => {
      globalThis.WebSocket = original;
    },
  };
}
