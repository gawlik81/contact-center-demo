import type { IStompSocket } from '@stomp/stompjs';

/** A STOMP frame as the client sent it (decoded). */
export interface SentFrame {
  command: string;
  headers: Record<string, string>;
  body: string;
}

const OPEN = 1;
const CLOSED = 3;

function decodeFrames(data: unknown): SentFrame[] {
  const text =
    typeof data === 'string'
      ? data
      : new TextDecoder().decode(
          data instanceof ArrayBuffer ? new Uint8Array(data) : (data as Uint8Array),
        );
  // A heartbeat is a bare EOL; frames end with NULL.
  return text
    .split('\0')
    .map((raw) => raw.replace(/^(\r?\n)+/, ''))
    .filter((raw) => raw.length > 0)
    .map((raw) => {
      const [head = '', ...rest] = raw.split('\n\n');
      const [command = '', ...lines] = head.split('\n');
      const headers: Record<string, string> = {};
      for (const line of lines) {
        const at = line.indexOf(':');
        if (at > 0 && !(line.slice(0, at) in headers))
          headers[line.slice(0, at)] = line.slice(at + 1);
      }
      return { command, headers, body: rest.join('\n\n') };
    });
}

function frame(command: string, headers: Record<string, string>, body = ''): string {
  const lines = Object.entries(headers).map(([key, value]) => `${key}:${value}`);
  return `${command}\n${lines.join('\n')}\n\n${body}\0`;
}

/**
 * The server side of one WebSocket as stompjs sees it (the same shape as React Native's
 * WebSocket). Tests open it, answer the CONNECT, push MESSAGE / ERROR frames and close it.
 */
export class FakeStompSocket implements IStompSocket {
  url: string;
  readyState = 0;
  binaryType: 'blob' | 'arraybuffer' = 'blob';
  onopen: ((ev?: unknown) => void) | null = null;
  onmessage: ((ev: { data: unknown }) => void) | null = null;
  onclose: ((ev?: unknown) => void) | null = null;
  onerror: ((ev: unknown) => void) | null = null;
  readonly sent: SentFrame[] = [];
  /** The client asked to close it (deactivate, a heartbeat loss, the connection timeout). */
  closedByClient = false;

  constructor(url: string) {
    this.url = url;
  }

  send(data: unknown): void {
    if (this.readyState !== OPEN)
      throw new Error('FakeStompSocket: send on a socket that is not open');
    this.sent.push(...decodeFrames(data));
  }

  close(): void {
    if (this.readyState === CLOSED) return;
    this.closedByClient = true;
    this.readyState = CLOSED;
    this.onclose?.({ code: 1000, reason: '', wasClean: true });
  }

  // ---- the server's side -------------------------------------------------------------------

  open(): void {
    this.readyState = OPEN;
    this.onopen?.({});
  }

  /** Answers the CONNECT (no heart-beats by default: tests move fake time a lot). */
  acceptConnect(heartBeat = '0,0'): void {
    this.push(frame('CONNECTED', { version: '1.2', 'heart-beat': heartBeat }));
  }

  /** `open()` + `acceptConnect()`. */
  connect(heartBeat?: string): void {
    this.open();
    this.acceptConnect(heartBeat);
  }

  /** A MESSAGE on the client's first subscription. */
  message(body: unknown): void {
    const subscription = this.frames('SUBSCRIBE')[0];
    this.push(
      frame(
        'MESSAGE',
        {
          destination: subscription?.headers.destination ?? '/unknown',
          subscription: subscription?.headers.id ?? 'sub-0',
          'message-id': `m-${this.sent.length}-${Math.random()}`,
          'content-type': 'application/json',
        },
        typeof body === 'string' ? body : JSON.stringify(body),
      ),
    );
  }

  error(code: string | null, message = 'refused'): void {
    this.push(frame('ERROR', code ? { code, message } : { message }));
  }

  /** The server (or the network) closes the socket. */
  drop(reason = '', code = 1006): void {
    if (this.readyState === CLOSED) return;
    this.readyState = CLOSED;
    this.onclose?.({ code, reason, wasClean: false });
  }

  push(raw: string): void {
    this.onmessage?.({ data: raw });
  }

  frames(command: string): SentFrame[] {
    return this.sent.filter((f) => f.command === command);
  }
}

/** Every socket the client opened, newest last. */
export class FakeStompServer {
  readonly sockets: FakeStompSocket[] = [];

  readonly factory = (url: string): IStompSocket => {
    const socket = new FakeStompSocket(url);
    this.sockets.push(socket);
    return socket;
  };

  get last(): FakeStompSocket {
    const socket = this.sockets.at(-1);
    if (!socket) throw new Error('FakeStompServer: no socket opened');
    return socket;
  }

  get open(): FakeStompSocket[] {
    return this.sockets.filter((s) => s.readyState !== CLOSED);
  }
}
