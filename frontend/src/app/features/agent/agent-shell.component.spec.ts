import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { NEVER, Subject } from 'rxjs';

import { WebSocketService } from '../../core/services/websocket.service';
import { AgentShellComponent } from './agent-shell.component';
import { AgentHotkeysService } from './services/agent-hotkeys.service';
import { AgentRecoveryService } from './services/agent-recovery.service';
import { AgentStatusService } from './services/agent-status.service';
import { CallLifecycleService } from './services/call-lifecycle.service';
import { CallUnloadGuardService } from './services/call-unload-guard.service';
import { ContactDraftStore } from './services/contact-draft.store';
import { ContactTabStore } from './services/contact-tab.store';
import { QueueStateService } from './services/queue-state.service';
import { SoftphoneService } from './services/softphone.service';

describe('AgentShellComponent logout cleanup', () => {
  const softphone = {
    twilioDeviceReady: signal(true),
    twilioDeviceError: signal(null),
    callOrLegActive: signal(false),
    resetForLogout: vi.fn(),
    initializeTwilioDevice: vi.fn(),
  };

  const recovery = { recoverAfterReconnect: vi.fn(), reset: vi.fn() };
  let events$: Subject<unknown>;

  beforeEach(async () => {
    vi.clearAllMocks();
    events$ = new Subject();
    TestBed.configureTestingModule({
      imports: [AgentShellComponent],
      providers: [
        {
          provide: WebSocketService,
          useValue: {
            connect: vi.fn(),
            disconnect: vi.fn(),
            onConnect: vi.fn(() => () => undefined),
            onReconnect: vi.fn(() => () => undefined),
            events$,
          },
        },
        {
          provide: AgentStatusService,
          useValue: { currentStatus: signal('OFFLINE'), initStatus: vi.fn(), stopStatus: vi.fn() },
        },
        { provide: SoftphoneService, useValue: softphone },
        { provide: AgentRecoveryService, useValue: recovery },
        { provide: CallLifecycleService, useValue: {} },
      ],
    });
    TestBed.overrideComponent(AgentShellComponent, {
      set: {
        template: '',
        imports: [],
        providers: [
          { provide: AgentHotkeysService, useValue: {} },
          { provide: CallUnloadGuardService, useValue: {} },
        ],
      },
    });
    await TestBed.compileComponents();
  });

  it('runs recovery on every WebSocket connect and resets it when the agent area is destroyed', () => {
    const ws = TestBed.inject(WebSocketService) as unknown as {
      onConnect: ReturnType<typeof vi.fn>;
    };
    const fixture = TestBed.createComponent(AgentShellComponent);
    fixture.detectChanges();

    // A new shell (also after logout -> login without a page reload) registers recovery afresh.
    expect(ws.onConnect).toHaveBeenCalledTimes(1);
    ws.onConnect.mock.calls[0][0]();
    expect(recovery.recoverAfterReconnect).toHaveBeenCalledTimes(1);

    fixture.destroy();
    expect(recovery.reset).toHaveBeenCalled();
  });

  it('keeps queue snapshots from the start and drops them on logout', () => {
    const fixture = TestBed.createComponent(AgentShellComponent);
    fixture.detectChanges();
    // Sent before anything else asks for the service: only the shell can have created it.
    events$.next({
      eventType: 'QUEUE_UPDATE',
      payload: { items: [{ id: 'q1', waitingSince: '2026-11-04T10:14:00Z' }] },
    });
    const queue = TestBed.inject(QueueStateService);
    expect(queue.queueItems()).toHaveLength(1);

    fixture.destroy();
    expect(queue.queueItems()).toEqual([]);
  });

  it('drops drafts, accepted flags and tabs when the agent area is destroyed', () => {
    const drafts = TestBed.inject(ContactDraftStore);
    const tabs = TestBed.inject(ContactTabStore);
    tabs.openTab({
      id: 't1',
      type: 'EMAIL',
      contactId: 'c1',
      customerName: 'Jan',
      customerIdentifier: 'x',
      status: 'ACTIVE',
      startedAt: new Date(),
    });
    drafts.setSocialReply('c1', 'szkic');
    drafts.markAccepted('c1');

    const fixture = TestBed.createComponent(AgentShellComponent);
    fixture.detectChanges();
    fixture.destroy();

    expect(softphone.resetForLogout).toHaveBeenCalled();
    expect(drafts.hasUnsentDraft('c1')).toBe(false);
    expect(drafts.markAccepted('c1')).toBe(true);
    expect(tabs.tabs()).toEqual([]);
  });
});

describe('AgentShellComponent call unload guard', () => {
  const callOrLegActive = signal(false);

  beforeEach(async () => {
    callOrLegActive.set(false);
    TestBed.configureTestingModule({
      imports: [AgentShellComponent],
      providers: [
        {
          provide: WebSocketService,
          useValue: {
            connect: vi.fn(),
            disconnect: vi.fn(),
            onConnect: vi.fn(() => () => undefined),
            onReconnect: vi.fn(() => () => undefined),
            events$: NEVER,
          },
        },
        {
          provide: AgentStatusService,
          useValue: { currentStatus: signal('OFFLINE'), initStatus: vi.fn(), stopStatus: vi.fn() },
        },
        {
          provide: SoftphoneService,
          useValue: {
            callOrLegActive,
            twilioDeviceReady: signal(true),
            twilioDeviceError: signal(null),
            resetForLogout: vi.fn(),
            initializeTwilioDevice: vi.fn(),
          },
        },
        {
          provide: AgentRecoveryService,
          useValue: { recoverAfterReconnect: vi.fn(), reset: vi.fn() },
        },
        { provide: CallLifecycleService, useValue: {} },
      ],
    });
    // The real CallUnloadGuardService stays in the shell's providers (not overridden).
    TestBed.overrideComponent(AgentShellComponent, {
      set: {
        template: '',
        imports: [],
        providers: [{ provide: AgentHotkeysService, useValue: {} }, CallUnloadGuardService],
      },
    });
    await TestBed.compileComponents();
  });

  afterEach(() => vi.restoreAllMocks());

  function unloadPrevented(): boolean {
    const event = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(event);
    return event.defaultPrevented;
  }

  it('warns before unload during a call while the shell lives, and stops after it is destroyed', () => {
    const fixture = TestBed.createComponent(AgentShellComponent);
    fixture.detectChanges();
    expect(unloadPrevented()).toBe(false);

    callOrLegActive.set(true);
    TestBed.tick();
    expect(unloadPrevented()).toBe(true);

    fixture.destroy();
    expect(unloadPrevented()).toBe(false);
  });
});
