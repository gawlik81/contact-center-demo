import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  DestroyRef,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule } from '@angular/forms';
import { TranslocoModule, TranslocoService } from '@jsverse/transloco';
import {
  debounceTime,
  distinctUntilChanged,
  catchError,
  of,
  EMPTY,
  finalize,
  filter,
  timer,
  switchMap,
  merge,
  Subject,
} from 'rxjs';
import { UserService } from '../../../services/user.service';
import { NotificationService } from '../../../../../core/services/notification.service';
import { AuthService } from '../../../../../core/services/auth.service';
import {
  MfaService,
  canResetMfa,
  classifyMfaResetFailure,
} from '../../../../../core/services/mfa.service';
import {
  statusReasonLabelKey,
  toStatusReason,
} from '../../../../../core/models/agent-status-reason';
import { ConfirmDialogComponent } from '../../../../../shared/components/confirm-dialog/confirm-dialog.component';
import { WebSocketService } from '../../../../../core/services/websocket.service';
import { PagedResponse, UserResponse, UserRole, UserStatus } from '../../../models/user.model';
import { AgentStatusChangedPayload, WsEvent } from '../../../../agent/models/ws-event.model';
import { UserFormComponent } from '../user-form/user-form.component';
import { UserDeleteModalComponent } from '../user-delete-modal/user-delete-modal.component';
import { UserResetPasswordModalComponent } from '../user-reset-password-modal/user-reset-password-modal.component';

/** How long (ms) the status-updated highlight animation stays on a row. */
const STATUS_FLASH_DURATION_MS = 2000;

/** Polling interval (ms) used when WebSocket is not connected. */
const POLLING_INTERVAL_MS = 30_000;

@Component({
  selector: 'app-user-list',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ReactiveFormsModule,
    TranslocoModule,
    UserFormComponent,
    UserDeleteModalComponent,
    UserResetPasswordModalComponent,
    ConfirmDialogComponent,
  ],
  templateUrl: './user-list.component.html',
  styleUrl: './user-list.component.scss',
})
export class UserListComponent implements OnInit {
  private readonly userService = inject(UserService);
  private readonly notifications = inject(NotificationService);
  private readonly transloco = inject(TranslocoService);
  private readonly auth = inject(AuthService);
  private readonly ws = inject(WebSocketService);
  private readonly mfa = inject(MfaService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private readonly fb = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);

  /** A (re)connected WS link asks for a silent refetch: events sent meanwhile are not replayed. */
  private readonly resync$ = new Subject<void>();

  readonly loading = signal(false);
  readonly users = signal<UserResponse[]>([]);
  readonly totalElements = signal(0);
  readonly totalPages = signal(0);

  readonly currentPage = signal(0);
  readonly pageSize = 20;

  /**
   * SUPERVISOR stracił zarządzanie użytkownikami (refaktor ról) – może wyłącznie
   * modyfikować skills agentów. ADMIN zachowuje pełne zarządzanie (create/edit/delete/
   * force-reset dowolnego użytkownika tenanta).
   */
  readonly isAdmin = computed(() => this.auth.currentRole() === 'ADMIN');

  /** FE-205: "Reset MFA" only for ADMIN, users with MFA, not the own account, never a SUPER_ADMIN. */
  canResetMfa(user: UserResponse): boolean {
    return canResetMfa(user, this.auth.currentUserId(), this.auth.currentRole());
  }

  /** User whose MFA reset awaits confirmation; the dialog is open while it is set. */
  readonly mfaResetUser = signal<UserResponse | null>(null);
  /** Id of the user whose reset request is in flight: blocks a second click on every row. */
  readonly mfaResettingId = signal<string | null>(null);

  mfaResetMessage(user: UserResponse): string {
    return this.transloco.translate('mfaReset.confirm', {
      name: `${user.firstName} ${user.lastName}`,
      email: user.email,
    });
  }

  openMfaReset(user: UserResponse): void {
    if (!this.canResetMfa(user) || this.mfaResettingId()) return;
    this.mfaResetUser.set(user);
  }

  cancelMfaReset(): void {
    this.mfaResetUser.set(null);
  }

  /**
   * The reset button disappears with the reload (the user no longer has MFA), so focus would fall
   * back to <body>: move it to the row's next action, or to the page title when the row is gone.
   */
  private focusRowAfterReload(userId: string): void {
    // After the reloaded table is rendered (it is replaced by a skeleton while loading).
    afterNextRender(
      () => {
        const root = this.host.nativeElement;
        const target =
          root.querySelector<HTMLElement>(
            `tr[data-user-id="${userId}"] .user-actions button:not([disabled])`,
          ) ?? root.querySelector<HTMLElement>('.user-list__title');
        target?.focus();
      },
      { injector: this.injector },
    );
  }

  confirmMfaReset(): void {
    const user = this.mfaResetUser();
    this.mfaResetUser.set(null);
    if (!user || this.mfaResettingId()) return;

    const name = `${user.firstName} ${user.lastName}`;
    this.mfaResettingId.set(user.id);
    this.mfa
      .resetUserMfa(user.id)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.mfaResettingId.set(null)),
      )
      .subscribe({
        next: () => {
          this.notifications.success(this.transloco.translate('mfaReset.success', { name }));
          this.loadUsers(() => this.focusRowAfterReload(user.id));
        },
        error: (err: unknown) => {
          const failure = classifyMfaResetFailure(err);
          if (failure === 'notEnabled') {
            this.notifications.info(this.transloco.translate('mfaReset.notEnabled', { name }));
            this.loadUsers(() => this.focusRowAfterReload(user.id));
            return;
          }
          this.notifications.error(this.transloco.translate(`mfaReset.${failure}`));
          if (failure === 'notFound') this.loadUsers(() => this.focusRowAfterReload(user.id));
        },
      });
  }

  /** SUPERVISOR może otworzyć edycję (tryb "tylko skille") wyłącznie dla agentów. */
  canEdit(user: UserResponse): boolean {
    return this.isAdmin() || user.role === 'AGENT';
  }

  readonly selectedUser = signal<UserResponse | null>(null);
  readonly showFormModal = signal(false);
  readonly showDeleteModal = signal(false);
  readonly showResetPasswordModal = signal(false);
  readonly isEditMode = signal(false);

  /** Set of agentIds whose status badge should display the "updated" flash animation. */
  readonly flashingAgentIds = signal<Set<string>>(new Set());

  readonly filterForm = this.fb.group({
    search: [''],
    skill: [''],
    status: ['' as UserStatus | ''],
    role: ['' as UserRole | ''],
  });

  readonly statusOptions: { value: UserStatus | ''; label: string }[] = [
    { value: '', label: 'supervisor.users.statusAll' },
    { value: 'AVAILABLE', label: 'agent.status.available' },
    { value: 'BUSY', label: 'agent.status.busy' },
    { value: 'AFTER_CONTACT', label: 'agent.status.afterContact' },
    { value: 'BREAK', label: 'agent.status.break' },
    { value: 'ACTIVE', label: 'common.active' },
    { value: 'INACTIVE', label: 'common.inactive' },
    { value: 'OFFLINE', label: 'agent.status.offline' },
  ];

  readonly roleOptions: { value: UserRole | ''; label: string }[] = [
    { value: '', label: 'supervisor.users.roleAll' },
    { value: 'AGENT', label: 'role.agent' },
    { value: 'SUPERVISOR', label: 'role.supervisor' },
    { value: 'ADMIN', label: 'role.admin' },
  ];

  reasonKey(user: UserResponse): string | null {
    return statusReasonLabelKey(user.status, user.statusReason);
  }

  ngOnInit(): void {
    this.filterForm.valueChanges
      .pipe(
        debounceTime(300),
        distinctUntilChanged((a, b) => JSON.stringify(a) === JSON.stringify(b)),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(() => {
        this.currentPage.set(0);
        this.loadUsers();
      });

    this.loadUsers();
    // Before initWebSocket(): the refresh stream must listen when the first connect fires.
    this.initSilentRefresh();
    this.initWebSocket();
  }

  /**
   * Registers the supervisor STOMP topic and listens for AGENT_STATUS_CHANGED
   * events. Updates only the affected agent row in-place without a full reload.
   */
  private initWebSocket(): void {
    const tenantId = this.auth.currentTenantId();
    if (!tenantId) return;

    const supervisorTopic = `/topic/tenant/${tenantId}/supervisor`;
    this.ws.registerTopic(supervisorTopic);

    // Unregister the topic when the component is destroyed so reconnects after
    // navigation do not resubscribe to a topic no longer needed.
    this.destroyRef.onDestroy(() => {
      this.ws.unregisterTopic(supervisorTopic);
      this.ws.disconnect();
    });

    // Fires on the first connect and on every reconnect.
    this.destroyRef.onDestroy(this.ws.onConnect(() => this.resync$.next()));

    // Same lifecycle as the supervisor dashboard: the page that shows live data owns the link
    // (the supervisor shell opens none, so without this the list only had 30 s polling).
    if (this.ws.connectionState() === 'DISCONNECTED') {
      this.ws.connect();
    }

    this.ws.events$
      .pipe(
        filter((e: WsEvent) => e.eventType === 'AGENT_STATUS_CHANGED'),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((e: WsEvent) => {
        const payload = e.payload as AgentStatusChangedPayload;
        this.applyStatusUpdate(
          payload.agentId,
          payload.status as UserStatus,
          toStatusReason(payload.statusReason),
        );
      });
  }

  /**
   * Refetches the current page without the skeleton: after every WS (re)connect, and every 30 s
   * while the WebSocket is disconnected, in error state or terminally rejected (FORBIDDEN /
   * SESSION_EXPIRED). The polling switches off automatically once WS reconnects.
   */
  private initSilentRefresh(): void {
    const polling$ = timer(POLLING_INTERVAL_MS, POLLING_INTERVAL_MS).pipe(
      filter(() => this.ws.isDown()),
    );
    merge(polling$, this.resync$)
      .pipe(
        switchMap(() =>
          this.userService.getUsers(this.buildFilterParams()).pipe(catchError(() => of(null))),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((response) => {
        if (response) {
          this.users.set(response.content);
          this.totalElements.set(response.totalElements);
          this.totalPages.set(response.totalPages);
        }
      });
  }

  /**
   * Applies a status change to a single agent in the local signal state.
   * Triggers a brief CSS flash animation on the affected row's status badge.
   */
  private applyStatusUpdate(
    agentId: string,
    newStatus: UserStatus,
    statusReason: string | null,
  ): void {
    this.users.update((list) =>
      list.map((u) => (u.id === agentId ? { ...u, status: newStatus, statusReason } : u)),
    );

    // Trigger flash animation.
    this.flashingAgentIds.update((ids) => {
      const next = new Set(ids);
      next.add(agentId);
      return next;
    });

    // Clear the flash class after the animation duration.
    setTimeout(() => {
      this.flashingAgentIds.update((ids) => {
        const next = new Set(ids);
        next.delete(agentId);
        return next;
      });
    }, STATUS_FLASH_DURATION_MS);
  }

  private buildFilterParams() {
    const { search, skill, status, role } = this.filterForm.getRawValue();
    return {
      page: this.currentPage(),
      size: this.pageSize,
      search: search ?? '',
      skill: skill ?? '',
      status: status ?? '',
      role: role ?? '',
    };
  }

  loadUsers(onLoaded?: () => void): void {
    this.loading.set(true);

    this.userService
      .getUsers(this.buildFilterParams())
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        catchError(() => {
          this.notifications.error(this.transloco.translate('supervisor.users.errorLoad'));
          const empty: PagedResponse<UserResponse> = {
            content: [],
            page: 0,
            size: this.pageSize,
            totalElements: 0,
            totalPages: 0,
            first: true,
            last: true,
          };
          return of(empty);
        }),
      )
      .subscribe((response) => {
        this.users.set(response.content);
        this.totalElements.set(response.totalElements);
        this.totalPages.set(response.totalPages);
        this.loading.set(false);
        onLoaded?.();
      });
  }

  openCreateModal(): void {
    if (!this.isAdmin()) return;
    this.selectedUser.set(null);
    this.isEditMode.set(false);
    this.showFormModal.set(true);
  }

  openEditModal(user: UserResponse): void {
    if (!this.canEdit(user)) return;
    this.selectedUser.set(user);
    this.isEditMode.set(true);
    this.showFormModal.set(true);
  }

  closeFormModal(): void {
    this.showFormModal.set(false);
    this.selectedUser.set(null);
  }

  onFormSaved(): void {
    this.closeFormModal();
    this.loadUsers();
  }

  openDeleteModal(user: UserResponse): void {
    if (!this.isAdmin()) return;
    this.selectedUser.set(user);
    this.showDeleteModal.set(true);
  }

  closeDeleteModal(): void {
    this.showDeleteModal.set(false);
    this.selectedUser.set(null);
  }

  onDeleteConfirmed(): void {
    const user = this.selectedUser();
    if (!user) return;

    this.userService
      .deleteUser(user.id)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        catchError((err) => {
          if (err?.status === 409) {
            this.notifications.warning(
              `"${user.firstName} ${user.lastName}" ${this.transloco.translate('supervisor.users.errorDeleteActive')}`,
            );
          } else {
            this.notifications.error(this.transloco.translate('supervisor.users.errorDelete'));
          }
          return of(null);
        }),
        finalize(() => this.closeDeleteModal()),
      )
      .subscribe((result) => {
        if (result !== null) {
          this.notifications.success(
            `"${user.firstName} ${user.lastName}" ${this.transloco.translate('supervisor.users.successDelete')}`,
          );
          this.loadUsers();
        }
      });
  }

  openResetPasswordModal(user: UserResponse): void {
    if (!this.isAdmin()) return;
    this.selectedUser.set(user);
    this.showResetPasswordModal.set(true);
  }

  closeResetPasswordModal(): void {
    this.showResetPasswordModal.set(false);
    this.selectedUser.set(null);
  }

  onResetPasswordConfirmed(): void {
    const user = this.selectedUser();
    if (!user) return;

    this.userService
      .forcePasswordReset(user.id)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        catchError(() => {
          this.notifications.error(this.transloco.translate('supervisor.users.errorResetPassword'));
          return EMPTY;
        }),
        finalize(() => this.closeResetPasswordModal()),
      )
      .subscribe(() => {
        this.notifications.success(
          `"${user.firstName} ${user.lastName}" ${this.transloco.translate('supervisor.users.successResetPassword')}`,
        );
        this.loadUsers();
      });
  }

  onPrevPage(): void {
    if (this.currentPage() > 0) {
      this.currentPage.update((p) => p - 1);
      this.loadUsers();
    }
  }

  onNextPage(): void {
    if (this.currentPage() + 1 < this.totalPages()) {
      this.currentPage.update((p) => p + 1);
      this.loadUsers();
    }
  }

  readonly firstItemIndex = (): number => this.currentPage() * this.pageSize + 1;

  readonly lastItemIndex = (): number =>
    Math.min((this.currentPage() + 1) * this.pageSize, this.totalElements());

  trackByUserId(_index: number, user: UserResponse): string {
    return user.id;
  }
}
