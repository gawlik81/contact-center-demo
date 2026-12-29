import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TranslocoService } from '@jsverse/transloco';
import { Subject } from 'rxjs';
import { NotificationService } from '../../../core/services/notification.service';
import { WebSocketService } from '../../../core/services/websocket.service';
import { WsEvent } from '../models/ws-event.model';
import { AgentStatusService } from './agent-status.service';

// Copied from the backend golden files (backend/app/src/test/resources/golden/websocket/):
// agent-status-changed-status-reason.json and agent-status-changed-minimal.json.
const AGENT_ID = '33333333-3333-4333-8333-333333333333';
const WITH_REASON = {
  eventType: 'AGENT_STATUS_CHANGED',
  tenantId: '11111111-1111-4111-8111-111111111111',
  payload: {
    agentId: AGENT_ID,
    status: 'BREAK',
    statusSince: '2026-11-04T10:15:30.123456Z',
    statusReason: 'NO_ANSWER',
  },
  timestamp: '2026-11-04T10:15:30.123456Z',
} as unknown as WsEvent;
const MINIMAL = {
  eventType: 'AGENT_STATUS_CHANGED',
  tenantId: '11111111-1111-4111-8111-111111111111',
  payload: { agentId: AGENT_ID, status: 'AVAILABLE' },
  timestamp: '2026-11-04T10:15:30.123456Z',
} as unknown as WsEvent;

describe('AgentStatusService statusReason (FE-218)', () => {
  let service: AgentStatusService;
  let http: HttpTestingController;
  let events$: Subject<WsEvent>;
  let connect: () => void;

  const flushMe = (extra: Record<string, unknown>) =>
    http.expectOne('/api/users/me').flush({ id: AGENT_ID, status: 'BREAK', ...extra });

  beforeEach(() => {
    events$ = new Subject<WsEvent>();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: WebSocketService,
          useValue: {
            events$,
            connectionState: signal('CONNECTED'),
            onWake: () => () => undefined,
            onConnect: (cb: () => void) => {
              connect = cb;
              return () => undefined;
            },
          },
        },
        { provide: NotificationService, useValue: { error: vi.fn() } },
        { provide: TranslocoService, useValue: { translate: (k: string) => k } },
      ],
    });
    service = TestBed.inject(AgentStatusService);
    http = TestBed.inject(HttpTestingController);
    service.initStatus();
  });

  afterEach(() => {
    service.stopStatus();
    http.verify();
  });

  it('takes the reason from the golden event and drops it with an event without one', () => {
    flushMe({ status: 'AVAILABLE' });
    events$.next(WITH_REASON);
    expect(service.currentStatus()).toBe('BREAK');
    expect(service.statusReason()).toBe('NO_ANSWER');

    events$.next(MINIMAL);
    expect(service.currentStatus()).toBe('AVAILABLE');
    expect(service.statusReason()).toBeNull();
  });

  it('keeps the reason after a page reload only while /users/me returns it', () => {
    flushMe({ statusReason: 'REJECTED' });
    expect(service.statusReason()).toBe('REJECTED');

    connect();
    flushMe({ statusReason: null });
    expect(service.statusReason()).toBeNull();
  });

  it('is not overwritten by an older /users/me answer', () => {
    flushMe({ statusReason: 'REJECTED', statusSince: '2026-11-04T10:00:00Z' });

    connect();
    flushMe({ statusReason: 'NO_ANSWER', statusSince: '2026-11-04T09:00:00Z' });

    expect(service.statusReason()).toBe('REJECTED');
  });

  it.each([undefined, null, '', 'SOMETHING_NEW'])('ignores the reason %j', (statusReason) => {
    flushMe({ statusReason });
    expect(service.currentStatus()).toBe('BREAK');
    expect(service.statusReason()).toBeNull();
  });

  it('clears the reason on the agent own status change', () => {
    flushMe({ statusReason: 'UNREACHABLE' });
    service.changeStatus('AVAILABLE').subscribe();
    http.expectOne('/api/users/me/status').flush(null);
    expect(service.statusReason()).toBeNull();
  });

  it('stopStatus() forgets the reason', () => {
    flushMe({ statusReason: 'NO_ANSWER' });
    service.stopStatus();
    expect(service.statusReason()).toBeNull();
  });
});
