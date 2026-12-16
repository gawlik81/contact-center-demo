import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { NEVER, of, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { AdminUserListComponent } from './admin-user-list.component';
import { AdminUserService } from '../../../services/admin-user.service';
import { AdminUserResponse } from '../../../models/admin-user.model';
import { TenantService } from '../../../../tenants/tenant.service';
import { AuthService } from '../../../../../core/services/auth.service';
import { MfaService } from '../../../../../core/services/mfa.service';
import { NotificationService } from '../../../../../core/services/notification.service';

function user(over: Partial<AdminUserResponse>): AdminUserResponse {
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
  user({ id: 'me', email: 'me@x.pl', role: 'SUPER_ADMIN', tenantId: null }),
  user({ id: 'with-mfa', email: 'mfa@x.pl' }),
  user({ id: 'no-mfa', email: 'none@x.pl', mfaEnabled: false }),
  user({ id: 'other-mfa', email: 'other@x.pl' }),
];

describe('AdminUserListComponent: reset MFA (FE-205)', () => {
  let fixture: ComponentFixture<AdminUserListComponent>;
  let component: AdminUserListComponent;
  let mfa: { resetUserMfa: ReturnType<typeof vi.fn> };
  let notifications: Record<'success' | 'error' | 'info', ReturnType<typeof vi.fn>>;
  let getUsers: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    // jsdom has no <dialog> modal API.
    HTMLDialogElement.prototype.showModal ??= function (this: HTMLDialogElement) {
      this.open = true;
    };
    HTMLDialogElement.prototype.close ??= function (this: HTMLDialogElement) {
      this.open = false;
    };
    mfa = { resetUserMfa: vi.fn() };
    notifications = { success: vi.fn(), error: vi.fn(), info: vi.fn() };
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
    TestBed.configureTestingModule({
      imports: [
        AdminUserListComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl: {} },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        { provide: AdminUserService, useValue: { getUsers } },
        {
          provide: TenantService,
          useValue: {
            getTenants: () =>
              of({ content: [], totalElements: 0, totalPages: 0, size: 200, number: 0 }),
          },
        },
        { provide: MfaService, useValue: mfa },
        { provide: NotificationService, useValue: notifications },
        {
          provide: AuthService,
          useValue: { currentUserId: () => 'me', currentRole: () => 'SUPER_ADMIN' },
        },
      ],
    });
    fixture = TestBed.createComponent(AdminUserListComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  function resetButtons(): HTMLButtonElement[] {
    return Array.from(fixture.nativeElement.querySelectorAll('button.btn-force-reset')).filter(
      (b) => (b as HTMLElement).title === 'mfaReset.action',
    ) as HTMLButtonElement[];
  }

  it('shows the button only for another user with MFA enabled', () => {
    expect(resetButtons().length).toBe(2);
    expect(component.canResetMfa(USERS[0])).toBe(false); // own account
    expect(component.canResetMfa(USERS[2])).toBe(false); // no MFA
    expect(component.canResetMfa(USERS[1])).toBe(true);
  });

  it('opens the confirmation with the consequences; cancel sends nothing', () => {
    resetButtons()[0].click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('app-confirm-dialog')).not.toBeNull();
    component.cancelMfaReset();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('app-confirm-dialog')).toBeNull();
    expect(mfa.resetUserMfa).not.toHaveBeenCalled();
  });

  it('204: success notice and the list is reloaded', () => {
    mfa.resetUserMfa.mockReturnValue(of(undefined));
    component.openMfaReset(USERS[1]);
    getUsers.mockClear();
    component.confirmMfaReset();
    expect(mfa.resetUserMfa).toHaveBeenCalledWith('with-mfa');
    expect(notifications.success).toHaveBeenCalled();
    expect(getUsers).toHaveBeenCalledTimes(1);
    expect(component.mfaResettingId()).toBeNull();
  });

  it('409 MFA_NOT_ENABLED: info notice and reload', () => {
    mfa.resetUserMfa.mockReturnValue(
      throwError(() => new HttpErrorResponse({ status: 409, error: { code: 'MFA_NOT_ENABLED' } })),
    );
    component.openMfaReset(USERS[1]);
    getUsers.mockClear();
    component.confirmMfaReset();
    expect(notifications.info).toHaveBeenCalled();
    expect(notifications.error).not.toHaveBeenCalled();
    expect(getUsers).toHaveBeenCalledTimes(1);
  });

  it('403: error notice, list unchanged', () => {
    mfa.resetUserMfa.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 403 })));
    component.openMfaReset(USERS[1]);
    getUsers.mockClear();
    component.confirmMfaReset();
    expect(notifications.error).toHaveBeenCalled();
    expect(getUsers).not.toHaveBeenCalled();
  });

  it('blocks a second request while one is in flight', () => {
    component.mfaResettingId.set('with-mfa');
    component.openMfaReset(USERS[3]);
    expect(component.mfaResetUser()).toBeNull();
    expect(mfa.resetUserMfa).not.toHaveBeenCalled();
  });

  it('422 (unknown user): error notice and the list is reloaded', () => {
    mfa.resetUserMfa.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 422 })));
    component.openMfaReset(USERS[1]);
    getUsers.mockClear();
    component.confirmMfaReset();
    expect(notifications.error).toHaveBeenCalledTimes(1);
    expect(getUsers).toHaveBeenCalledTimes(1);
  });

  it('while one reset is in flight, a click on another row neither opens nor sends', () => {
    mfa.resetUserMfa.mockReturnValue(NEVER);
    component.openMfaReset(USERS[1]);
    component.confirmMfaReset();
    expect(component.mfaResettingId()).toBe('with-mfa');
    fixture.detectChanges();
    expect(resetButtons().every((b) => b.disabled)).toBe(true);

    component.openMfaReset(USERS[3]);
    expect(component.mfaResetUser()).toBeNull();
    component.confirmMfaReset();
    expect(mfa.resetUserMfa).toHaveBeenCalledTimes(1);
  });

  it('after a successful reset the focus moves into the reloaded row, not to <body>', () => {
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
