import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { Subject } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '../../core/services/auth.service';
import { WebSocketService, WsConnectionState } from '../../core/services/websocket.service';
import { SupervisorDashboardComponent } from './supervisor-dashboard.component';
import { SupervisorMetricsService } from './services/supervisor-metrics.service';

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
