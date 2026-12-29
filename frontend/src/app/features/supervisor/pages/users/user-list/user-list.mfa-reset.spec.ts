import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { NEVER, Subject, of, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { UserListComponent } from './user-list.component';
import { UserService } from '../../../services/user.service';
import { UserResponse, UserRole } from '../../../models/user.model';
import { AuthService } from '../../../../../core/services/auth.service';
import { MfaService } from '../../../../../core/services/mfa.service';
import { NotificationService } from '../../../../../core/services/notification.service';
import { WebSocketService } from '../../../../../core/services/websocket.service';

function user(over: Partial<UserResponse>): UserResponse {
  return {
    id: 'u',
    tenantId: 't1',
    email: 'a@x.pl',
    firstName: 'Ala',
    lastName: 'Nowak',
    role: 'AGENT',
    status: 'OFFLINE',
    active: true,
    skills: [],
    passwordResetRequired: false,
    mfaEnabled: true,
    lastLoginAt: null,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
    ...over,
  };
}

const USERS = [
  user({ id: 'me', email: 'me@x.pl', role: 'ADMIN' }),
  user({ id: 'with-mfa', email: 'mfa@x.pl' }),
  user({ id: 'no-mfa', email: 'none@x.pl', mfaEnabled: false }),
  user({ id: 'platform', email: 'root@x.pl', role: 'SUPER_ADMIN' }),
  user({ id: 'other-mfa', email: 'other@x.pl' }),
];

describe('UserListComponent: reset MFA (FE-205)', () => {
  let fixture: ComponentFixture<UserListComponent>;
  let component: UserListComponent;
  let mfa: { resetUserMfa: ReturnType<typeof vi.fn> };
  let notifications: Record<'success' | 'error' | 'info' | 'warning', ReturnType<typeof vi.fn>>;
  let getUsers: ReturnType<typeof vi.fn>;
  let role: UserRole;

  function setup(currentRole: UserRole): void {
    role = currentRole;
    TestBed.configureTestingModule({
      imports: [
        UserListComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl: {} },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        { provide: UserService, useValue: { getUsers } },
        { provide: MfaService, useValue: mfa },
        { provide: NotificationService, useValue: notifications },
        {
          provide: AuthService,
          useValue: {
            currentUserId: () => 'me',
            currentRole: () => role,
            currentTenantId: () => null,
          },
        },
        {
          provide: WebSocketService,
          useValue: {
            registerTopic: vi.fn(),
            unregisterTopic: vi.fn(),
            events$: new Subject(),
            isDown: () => false,
            onConnect: () => () => undefined,
          },
        },
      ],
    });
    fixture = TestBed.createComponent(UserListComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  }

  beforeEach(() => {
    // jsdom has no <dialog> modal API.
    HTMLDialogElement.prototype.showModal ??= function (this: HTMLDialogElement) {
      this.open = true;
    };
    HTMLDialogElement.prototype.close ??= function (this: HTMLDialogElement) {
      this.open = false;
    };
    mfa = { resetUserMfa: vi.fn() };
    notifications = { success: vi.fn(), error: vi.fn(), info: vi.fn(), warning: vi.fn() };
    getUsers = vi.fn().mockReturnValue(
      of({
        content: USERS,
        page: 0,
        size: 20,
        totalElements: 5,
        totalPages: 1,
        first: true,
        last: true,
      }),
    );
  });

  function resetButtons(): HTMLButtonElement[] {
    return Array.from(
      fixture.nativeElement.querySelectorAll('button[title="mfaReset.action"]'),
    ) as HTMLButtonElement[];
  }

  it('ADMIN: only users with MFA, not self and not a SUPER_ADMIN', () => {
    setup('ADMIN');
    expect(resetButtons().length).toBe(2);
    expect(component.canResetMfa(USERS[0])).toBe(false);
    expect(component.canResetMfa(USERS[1])).toBe(true);
    expect(component.canResetMfa(USERS[2])).toBe(false);
    expect(component.canResetMfa(USERS[3])).toBe(false);
  });

  it('SUPERVISOR never sees the button', () => {
    setup('SUPERVISOR');
    expect(resetButtons().length).toBe(0);
    expect(component.canResetMfa(USERS[1])).toBe(false);
  });

  it('confirming sends the reset, shows success and reloads', () => {
    setup('ADMIN');
    mfa.resetUserMfa.mockReturnValue(of(undefined));
    resetButtons()[0].click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('app-confirm-dialog')).not.toBeNull();
    getUsers.mockClear();
    component.confirmMfaReset();
    expect(mfa.resetUserMfa).toHaveBeenCalledWith('with-mfa');
    expect(notifications.success).toHaveBeenCalled();
    expect(getUsers).toHaveBeenCalledTimes(1);
  });

  it('cancel sends nothing', () => {
    setup('ADMIN');
    component.openMfaReset(USERS[1]);
    component.cancelMfaReset();
    expect(mfa.resetUserMfa).not.toHaveBeenCalled();
    expect(component.mfaResetUser()).toBeNull();
  });

  it('409 MFA_NOT_ENABLED: info and reload; 404: error and reload; 403: error only', () => {
    setup('ADMIN');
    const fail = (status: number, code?: string) =>
      mfa.resetUserMfa.mockReturnValue(
        throwError(() => new HttpErrorResponse({ status, error: code ? { code } : null })),
      );

    fail(409, 'MFA_NOT_ENABLED');
    component.openMfaReset(USERS[1]);
    getUsers.mockClear();
    component.confirmMfaReset();
    expect(notifications.info).toHaveBeenCalled();
    expect(getUsers).toHaveBeenCalledTimes(1);

    fail(404);
    component.openMfaReset(USERS[1]);
    getUsers.mockClear();
    component.confirmMfaReset();
    expect(notifications.error).toHaveBeenCalledTimes(1);
    expect(getUsers).toHaveBeenCalledTimes(1);

    fail(403);
    component.openMfaReset(USERS[1]);
    getUsers.mockClear();
    component.confirmMfaReset();
    expect(notifications.error).toHaveBeenCalledTimes(2);
    expect(getUsers).not.toHaveBeenCalled();
  });

  it('422 (unknown user): error notice and the list is reloaded', () => {
    setup('ADMIN');
    mfa.resetUserMfa.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 422 })));
    component.openMfaReset(USERS[1]);
    getUsers.mockClear();
    component.confirmMfaReset();
    expect(notifications.error).toHaveBeenCalledTimes(1);
    expect(getUsers).toHaveBeenCalledTimes(1);
  });

  it('while one reset is in flight, a click on another row neither opens nor sends', () => {
    setup('ADMIN');
    mfa.resetUserMfa.mockReturnValue(NEVER);
    component.openMfaReset(USERS[1]);
    component.confirmMfaReset();
    expect(component.mfaResettingId()).toBe('with-mfa');
    fixture.detectChanges();
    expect(resetButtons().every((b) => b.disabled)).toBe(true);

    component.openMfaReset(USERS[4]);
    expect(component.mfaResetUser()).toBeNull();
    component.confirmMfaReset();
    expect(mfa.resetUserMfa).toHaveBeenCalledTimes(1);
  });

  it('after a successful reset the focus moves into the reloaded row, not to <body>', () => {
    setup('ADMIN');
    vi.useFakeTimers();
    try {
      document.body.appendChild(fixture.nativeElement);
      mfa.resetUserMfa.mockReturnValue(of(undefined));
      component.openMfaReset(USERS[1]);
      component.confirmMfaReset();
      fixture.detectChanges();
      vi.runAllTimers();
      const active = document.activeElement as HTMLElement;
      expect(active).not.toBe(document.body);
      expect(active.closest('tr')?.getAttribute('data-user-id')).toBe('with-mfa');
    } finally {
      vi.useRealTimers();
      fixture.nativeElement.remove();
    }
  });

  it.each([
    [409, 'MFA_NOT_ENABLED'],
    [422, undefined],
  ])('a reload after %s also restores the focus (row, else the title)', (status, code) => {
    setup('ADMIN');
    document.body.appendChild(fixture.nativeElement);
    try {
      mfa.resetUserMfa.mockReturnValue(
        throwError(() => new HttpErrorResponse({ status, error: code ? { code } : null })),
      );
      component.openMfaReset(USERS[1]);
      component.confirmMfaReset();
      fixture.detectChanges();
      const active = document.activeElement as HTMLElement;
      expect(active).not.toBe(document.body);
      expect(active.closest('tr')?.getAttribute('data-user-id') ?? active.tagName).toMatch(
        /with-mfa|H1/,
      );
    } finally {
      fixture.nativeElement.remove();
    }
  });
});
