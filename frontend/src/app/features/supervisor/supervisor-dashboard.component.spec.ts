import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { Subject } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '../../core/services/auth.service';
import { WebSocketService, WsConnectionState } from '../../core/services/websocket.service';
import { SupervisorDashboardComponent } from './supervisor-dashboard.component';
import { SupervisorMetricsService } from './services/supervisor-metrics.service';
import { GOLDEN, GOLDEN_MS } from '../../core/utils/ws-golden-fixtures';

/** The WS notice follows the debounced `displayState` (FE-155), not the raw `connectionState`. */
describe('SupervisorDashboardComponent WS banner (FE-155)', () => {
  let fixture: ComponentFixture<SupervisorDashboardComponent>;
  const displayState = signal<WsConnectionState>('CONNECTED');
  const connectionState = signal<WsConnectionState>('CONNECTED');
  const isTerminal = signal(false);
  const banner = () => (fixture.nativeElement as HTMLElement).querySelector('.ws-banner');

  beforeEach(async () => {
    displayState.set('CONNECTED');
    connectionState.set('CONNECTED');
    isTerminal.set(false);
    TestBed.configureTestingModule({
      imports: [
        SupervisorDashboardComponent,
        TranslocoTestingModule.forRoot({
          langs: { en: {} },
          translocoConfig: { availableLangs: ['en'], defaultLang: 'en' },
        }),
      ],
      providers: [
        {
          provide: WebSocketService,
          useValue: {
            events$: new Subject(),
            displayState,
            connectionState,
            isTerminal,
            connect: vi.fn(),
            disconnect: vi.fn(),
          },
        },
        { provide: AuthService, useValue: { currentTenantId: () => 't-1' } },
        {
          provide: SupervisorMetricsService,
          useValue: { metrics: signal(null), subscribe: vi.fn(), unsubscribe: vi.fn() },
        },
      ],
    });
    fixture = TestBed.createComponent(SupervisorDashboardComponent);
    fixture.detectChanges();
  });

  it('shows no banner while displayState is CONNECTED, even if the raw state dropped', () => {
    connectionState.set('DISCONNECTED');
    fixture.detectChanges();
    expect(banner()).toBeNull();
  });

  it('DISCONNECTED is a polite status', () => {
    displayState.set('DISCONNECTED');
    fixture.detectChanges();
    expect(banner()?.getAttribute('role')).toBe('status');
    expect(banner()?.getAttribute('aria-live')).toBe('polite');
  });

  it('FORBIDDEN is an assertive alert', () => {
    displayState.set('FORBIDDEN');
    isTerminal.set(true);
    fixture.detectChanges();
    expect(banner()?.getAttribute('role')).toBe('alert');
    expect(banner()?.getAttribute('aria-live')).toBe('assertive');
  });
});

describe('SupervisorDashboardComponent break time (FE-187)', () => {
  let component: { breakMinutes(a: unknown): number };

  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date(GOLDEN_MS.statusSinceAfterContact + 5 * 60_000));
    TestBed.configureTestingModule({
      imports: [
        SupervisorDashboardComponent,
        TranslocoTestingModule.forRoot({
          langs: { en: {} },
          translocoConfig: { availableLangs: ['en'], defaultLang: 'en' },
        }),
      ],
      providers: [
        {
          provide: WebSocketService,
          useValue: {
            events$: new Subject(),
            displayState: signal('CONNECTED'),
            connectionState: signal('CONNECTED'),
            isTerminal: signal(false),
            connect: vi.fn(),
            disconnect: vi.fn(),
          },
        },
        { provide: AuthService, useValue: { currentTenantId: () => 't-1' } },
        {
          provide: SupervisorMetricsService,
          useValue: { metrics: signal(null), subscribe: vi.fn(), unsubscribe: vi.fn() },
        },
      ],
    });
    component = TestBed.createComponent(SupervisorDashboardComponent)
      .componentInstance as unknown as typeof component;
  });

  afterEach(() => vi.useRealTimers());

  const agent = (breakStartedAt: unknown) => ({ status: 'BREAK', breakStartedAt });

  it('counts minutes from epoch seconds, ISO and tolerates garbage', () => {
    expect(component.breakMinutes(agent(GOLDEN.statusSinceAfterContact))).toBe(5);
    expect(component.breakMinutes(agent('2026-11-04T10:15:30.500Z'))).toBe(5);
    expect(component.breakMinutes(agent(null))).toBe(0);
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    expect(component.breakMinutes(agent('garbage'))).toBe(0);
    expect(warn).toHaveBeenCalledTimes(1);
    warn.mockRestore();
  });
});
