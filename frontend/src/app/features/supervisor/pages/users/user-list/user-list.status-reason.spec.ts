import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslocoService, TranslocoTestingModule } from '@jsverse/transloco';
import { Subject, firstValueFrom, of } from 'rxjs';
import de from '../../../../../../../public/i18n/de.json';
import en from '../../../../../../../public/i18n/en.json';
import pl from '../../../../../../../public/i18n/pl.json';
import uk from '../../../../../../../public/i18n/uk.json';
import { AuthService } from '../../../../../core/services/auth.service';
import { MfaService } from '../../../../../core/services/mfa.service';
import { NotificationService } from '../../../../../core/services/notification.service';
import { WebSocketService } from '../../../../../core/services/websocket.service';
import { WsEvent } from '../../../../agent/models/ws-event.model';
import { UserResponse } from '../../../models/user.model';
import { UserService } from '../../../services/user.service';
import { UserListComponent } from './user-list.component';

describe('UserListComponent status reason (FE-218)', () => {
  let fixture: ComponentFixture<UserListComponent>;
  let events$: Subject<WsEvent>;
  const connect = vi.fn();
  const disconnect = vi.fn();
  const offConnect = vi.fn();
  let onConnect: () => void;
  let getUsers: ReturnType<typeof vi.fn>;

  const reasons = () =>
    Array.from<HTMLElement>(fixture.nativeElement.querySelectorAll('.status-reason')).map((e) =>
      e.textContent?.trim(),
    );
  const emit = (payload: Record<string, unknown>) => {
    events$.next({
      eventType: 'AGENT_STATUS_CHANGED',
      payload: { agentId: 'a', ...payload },
    } as unknown as WsEvent);
    fixture.detectChanges();
  };

  async function setup(
    over: Partial<UserResponse>,
    wsState: 'DISCONNECTED' | 'CONNECTING' | 'CONNECTED' = 'DISCONNECTED',
  ): Promise<void> {
    const user = {
      id: 'a',
      email: 'a@example.com',
      firstName: 'Ala',
      lastName: 'Nowak',
      role: 'AGENT',
      status: 'BREAK',
      skills: [],
      ...over,
    } as UserResponse;
    events$ = new Subject<WsEvent>();
    getUsers = vi.fn(() => of({ content: [user], totalElements: 1, totalPages: 1 }));
    TestBed.configureTestingModule({
      imports: [
        UserListComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl, en, de, uk } as never,
          translocoConfig: { availableLangs: ['pl', 'en', 'de', 'uk'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        { provide: UserService, useValue: { getUsers } },
        { provide: MfaService, useValue: {} },
        { provide: NotificationService, useValue: {} },
        {
          provide: AuthService,
          useValue: {
            currentUserId: () => 'me',
            currentRole: () => 'SUPERVISOR',
            currentTenantId: () => 't1',
          },
        },
        {
          provide: WebSocketService,
          useValue: {
            events$,
            connect,
            disconnect,
            connectionState: signal(wsState),
            onConnect: (cb: () => void) => {
              onConnect = cb;
              return offConnect;
            },
            registerTopic: vi.fn(),
            unregisterTopic: vi.fn(),
            isDown: () => false,
          },
        },
      ],
    });
    await TestBed.compileComponents();
    await firstValueFrom(TestBed.inject(TranslocoService).load('pl'));
    fixture = TestBed.createComponent(UserListComponent);
    fixture.detectChanges();
  }

  beforeEach(() => vi.clearAllMocks());

  it.each([
    ['NO_ANSWER', 'Nieodebrane połączenie na telefonie'],
    ['REJECTED', 'Odrzucone połączenie na telefonie'],
    ['UNREACHABLE', 'Telefon nieosiągalny podczas połączenia'],
  ])('shows %s from REST as text in the status cell', async (statusReason, text) => {
    await setup({ statusReason });
    expect(reasons()).toEqual([text]);
    expect(fixture.nativeElement.querySelector('.status-reason').closest('td').textContent).toMatch(
      /Przerwa/,
    );
  });

  it.each([undefined, null, 'SOMETHING_NEW'])('renders no label for %j', async (statusReason) => {
    await setup({ statusReason });
    expect(reasons()).toEqual([]);
  });

  it('follows the WS events live: reason appears and goes with the next change', async () => {
    await setup({ status: 'AVAILABLE' });
    emit({ status: 'BREAK', statusReason: 'REJECTED' });
    expect(reasons()).toEqual(['Odrzucone połączenie na telefonie']);

    emit({ status: 'AVAILABLE' });
    expect(reasons()).toEqual([]);

    emit({ status: 'BREAK' });
    expect(reasons()).toEqual([]);
  });

  it('opens the WS link while the page is up and closes it afterwards', async () => {
    await setup({});
    expect(connect).toHaveBeenCalledTimes(1);
    fixture.destroy();
    expect(disconnect).toHaveBeenCalledTimes(1);
  });

  it.each(['CONNECTING', 'CONNECTED'] as const)(
    'does not call connect() when %s',
    async (state) => {
      await setup({}, state);
      expect(connect).not.toHaveBeenCalled();
    },
  );

  it('refetches silently on (re)connect and picks up what the events missed', async () => {
    await setup({ statusReason: 'NO_ANSWER' });
    getUsers.mockClear();
    getUsers.mockReturnValue(
      of({
        content: [{ id: 'a', status: 'AVAILABLE', role: 'AGENT', skills: [] }],
        totalElements: 1,
        totalPages: 1,
      }),
    );

    onConnect();
    expect(fixture.componentInstance.loading()).toBe(false);
    fixture.detectChanges();

    expect(getUsers).toHaveBeenCalledTimes(1);
    expect(reasons()).toEqual([]);
    fixture.destroy();
    expect(offConnect).toHaveBeenCalledTimes(1);
  });
});
