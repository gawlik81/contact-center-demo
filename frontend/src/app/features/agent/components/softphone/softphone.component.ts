import {
  ChangeDetectionStrategy,
  Component,
  Input,
  OnInit,
  OnDestroy,
  ElementRef,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { Subscription } from 'rxjs';
import { FormsModule } from '@angular/forms';
import { TranslocoModule } from '@jsverse/transloco';
import { SoftphoneService } from '../../services/softphone.service';
import { ContactTab } from '../../models/contact-tab.model';
import { CallSession, TransferMode, TransferTargetType } from '../../models/call-session.model';
import { ScheduleInboundCallbackModalComponent } from '../schedule-inbound-callback-modal/schedule-inbound-callback-modal.component';
import { ScheduledCallbackDto } from '../../models/callback.model';
import { AGENT_SHORTCUTS } from '../../models/agent-shortcuts.model';
import { CallLifecycleService } from '../../services/call-lifecycle.service';
import { ContactTabStore } from '../../services/contact-tab.store';
import {
  AgentRecoveryService,
  CALL_NOT_RESTORED_POLL_MS,
} from '../../services/agent-recovery.service';
import { ContactDraftStore } from '../../services/contact-draft.store';
import { TransferAgentListComponent } from '../transfer-agent-list/transfer-agent-list.component';
import { TransferQueueListComponent } from '../transfer-queue-list/transfer-queue-list.component';

/** Mirrors `@Pattern` on the backend `TransferCallRequest.phoneNumber`, which does no trimming. */
const E164 = /^\+[1-9]\d{6,14}$/;

@Component({
  selector: 'app-softphone',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    FormsModule,
    TranslocoModule,
    ScheduleInboundCallbackModalComponent,
    TransferAgentListComponent,
    TransferQueueListComponent,
  ],
  templateUrl: './softphone.component.html',
  styleUrl: './softphone.component.scss',
})
export class SoftphoneComponent implements OnInit, OnDestroy {
  @Input({ required: true }) tab!: ContactTab;

  protected readonly softphone = inject(SoftphoneService);
  private readonly tabStore = inject(ContactTabStore);
  private readonly drafts = inject(ContactDraftStore);
  private readonly calls = inject(CallLifecycleService);
  protected readonly recovery = inject(AgentRecoveryService);

  protected readonly session = this.softphone.session;
  protected readonly shortcuts = AGENT_SHORTCUTS;

  /** i18n key of the outcome of the last "check again" on a call-not-restored card. */
  /** Seconds between the automatic checks (a param of the card text, never hardcoded in it). */
  protected readonly pollSeconds = CALL_NOT_RESTORED_POLL_MS / 1000;

  protected readonly checkResult = signal<string | null>(null);

  /** Asks the backend whether the call has ended (the card then turns into ACW by itself). */
  protected async checkCallState(): Promise<void> {
    if (this.recovery.loading()) return;
    this.checkResult.set(null);
    await this.recovery.checkAgain('card');
    // The card is replaced by the ACW form when the call ended; this text is for "not yet".
    this.checkResult.set(
      this.recovery.lastRun()?.ok === false || this.recovery.lastRun()?.degraded
        ? 'agent.softphone.callNotRestored.checkFailed'
        : 'agent.softphone.callNotRestored.stillOpen',
    );
  }

  private readonly answerBtn = viewChild<ElementRef<HTMLButtonElement>>('answerBtn');

  protected readonly transferMode = signal<TransferMode>('BLIND');
  protected readonly transferTarget = signal<string>('');
  protected readonly attendedConnected = signal<boolean>(false);
  protected readonly transferTargetType = signal<TransferTargetType>('PHONE');
  /** True while an HTTP transfer request is in flight — disables transfer buttons */
  protected readonly isTransferring = signal<boolean>(false);

  protected readonly transferTargetTabs = computed<TransferTargetType[]>(() => {
    // Queue transfer only makes sense for calls that arrived through a queue.
    // Outbound calls have no queueName; also guard against direction being temporarily wrong
    // when CONTACT_ASSIGNED creates the tab before CALL_OUTBOUND corrects it.
    const s = this.session();
    const hasQueue = s != null && s.queueName != null && s.queueName.length > 0;
    return hasQueue ? ['PHONE', 'AGENT', 'QUEUE'] : ['PHONE', 'AGENT'];
  });

  protected readonly transferTargetValid = computed(() => E164.test(this.transferTarget()));

  protected readonly formattedDuration = computed(() => {
    const s = this.session();
    if (!s) return '00:00';
    return this.formatSeconds(s.duration);
  });

  protected readonly formattedHoldDuration = computed(() => {
    const s = this.session();
    if (!s || !s.holdStartedAt) return '00:00';
    const elapsed = Math.floor((new Date().getTime() - s.holdStartedAt.getTime()) / 1000);
    return this.formatSeconds(elapsed);
  });

  protected readonly customerInitial = computed(() => {
    const s = this.session();
    return s ? s.customerName.charAt(0).toUpperCase() : '?';
  });

  private holdTickInterval: ReturnType<typeof setInterval> | null = null;
  private consultAnsweredSub: Subscription | null = null;
  private consultCancelledSub: Subscription | null = null;

  ngOnInit(): void {
    // Force re-render of hold timer tick
    this.holdTickInterval = setInterval(() => {
      // Reading the signal will not re-render by itself when ON_HOLD;
      // we need a small auxiliary signal to trigger CD.
      this._holdTick.update((v) => v + 1);
    }, 1000);

    // Set attendedConnected only when consultation target actually answers (WS event),
    // NOT when the HTTP initiation request returns.
    this.consultAnsweredSub = this.softphone.consultAnswered$.subscribe(() => {
      this.attendedConnected.set(true);
    });
    this.consultCancelledSub = this.softphone.consultCancelled$.subscribe(() => {
      this.attendedConnected.set(false);
    });
  }

  ngOnDestroy(): void {
    if (this.holdTickInterval !== null) {
      clearInterval(this.holdTickInterval);
    }
    this.consultAnsweredSub?.unsubscribe();
    this.consultCancelledSub?.unsubscribe();
  }

  // auxiliary tick to force hold-timer re-evaluation in OnPush
  protected readonly _holdTick = signal(0);

  /** Moves focus to "Odbierz" (called by the desktop when the call starts ringing). */
  focusAnswerButton(): void {
    this.answerBtn()?.nativeElement.focus();
  }

  protected answer(): void {
    this.softphone.answerCall();
  }

  protected reject(): void {
    this.calls.rejectRingingCall();
  }

  protected hangup(): void {
    this.softphone.hangupCall();
  }

  protected toggleMute(): void {
    this.softphone.toggleMute();
  }

  protected toggleHold(): void {
    this.softphone.toggleHold();
  }

  protected setTransferMode(mode: TransferMode): void {
    this.transferMode.set(mode);
    this.transferTarget.set('');
    this.attendedConnected.set(false);
  }

  protected setTransferTargetType(type: TransferTargetType): void {
    this.transferTargetType.set(type);
    this.transferTarget.set('');
    this.attendedConnected.set(false);
  }

  protected onTransferTargetChange(value: string): void {
    this.transferTarget.set(value);
  }

  protected submitTransfer(): void {
    const target = this.transferTarget();
    if (!this.transferTargetValid() || this.isTransferring()) return;
    this.isTransferring.set(true);
    this.attendedConnected.set(false);
    if (this.transferMode() === 'BLIND') {
      this.softphone.initiateBlindTransfer(target, () => this.isTransferring.set(false));
    } else {
      this.softphone.initiateAttendedTransfer(target, () => {
        this.isTransferring.set(false);
      });
    }
  }

  protected completeAttended(): void {
    if (this.isTransferring()) return;
    this.isTransferring.set(true);
    this.softphone.completeAttendedTransfer(() => this.isTransferring.set(false));
  }

  protected cancelTransfer(): void {
    // The panel resets only once the consultation is really down (see cancelTransfer in service).
    this.softphone.cancelTransfer(() => this.resetAfterCancel());
  }

  private resetAfterCancel(): void {
    this.transferTarget.set('');
    this.attendedConnected.set(false);
    this.isTransferring.set(false);
    // After cancelling attended, close the transfer panel so the main ACTIVE view shows
    this._showTransferPanel.set(false);
  }

  protected openTransferView(): void {
    const s = this.session();
    if (!s || s.state !== 'ACTIVE') return;
    // temporarily set state via service (no direct mutation)
    // We show the transfer panel by setting a local signal;
    // actual state change happens only when the user confirms
    this._showTransferPanel.set(true);
  }

  protected closeTransferPanel(): void {
    this._showTransferPanel.set(false);
    this.transferTarget.set('');
    this.attendedConnected.set(false);
    this.transferTargetType.set('PHONE');
  }

  protected readonly _showTransferPanel = signal(false);
  protected readonly _showNotePanel = signal(false);

  /**
   * A method on purpose: `tab` is a plain @Input, so a computed() would not notice a contactId
   * change. Called from the template it re-reads the store signal on every render.
   */
  protected currentNote(): string {
    return this.drafts.phoneNote(this.tab.contactId);
  }

  /** Whether the schedule-callback modal is open */
  protected readonly _showCallbackModal = signal(false);

  /** Set after a callback is successfully scheduled – shows a badge */
  protected readonly _callbackScheduled = signal(false);

  /**
   * True when active PHONE tab is a call (INBOUND or OUTBOUND) that can have a callback scheduled.
   * The same ScheduleInboundCallbackModalComponent handles both directions.
   */
  protected readonly canScheduleCallback = computed(
    () =>
      this.tab.type === 'PHONE' &&
      (this.tab.direction === 'INBOUND' || this.tab.direction === 'OUTBOUND'),
  );

  protected openNotePanel(): void {
    this._showNotePanel.set(true);
  }

  protected closeNotePanel(): void {
    this._showNotePanel.set(false);
  }

  protected onNoteChange(value: string): void {
    this.drafts.setPhoneNote(this.tab.contactId, value);
  }

  protected openCallbackModal(): void {
    this._showCallbackModal.set(true);
    this.softphone.callbackModalOpen.set(true);
  }

  protected onCallbackScheduled(_dto: ScheduledCallbackDto): void {
    this._showCallbackModal.set(false);
    this._callbackScheduled.set(true);
    this.softphone.callbackModalOpen.set(false);
    this.wrapIfCallEnded();
  }

  protected onCallbackCancelled(): void {
    this._showCallbackModal.set(false);
    this.softphone.callbackModalOpen.set(false);
    this.wrapIfCallEnded();
  }

  /**
   * If the call has already ended while the callback modal was open,
   * trigger the ACW (wrapping) phase now that the modal is closed.
   */
  private wrapIfCallEnded(): void {
    const s = this.softphone.session();
    if (!s || s.state === 'ENDED') {
      this.tabStore.markAsWrapping(this.tab.id);
    }
  }

  protected onAgentSelected(event: {
    agentId: string;
    displayName: string;
    mode: TransferMode;
  }): void {
    const session = this.session();
    if (!session || this.isTransferring()) return;
    this.isTransferring.set(true);
    this.attendedConnected.set(false);
    if (event.mode === 'BLIND') {
      this.softphone.initiateBlindTransferToAgent(
        session.contactId,
        event.agentId,
        event.displayName,
        () => this.isTransferring.set(false),
      );
    } else {
      this.softphone.initiateAttendedTransferToAgent(
        session.contactId,
        event.agentId,
        event.displayName,
        () => {
          this.isTransferring.set(false);
        },
      );
    }
  }

  protected onQueueSelected(event: { queueId: string; displayName: string }): void {
    const session = this.session();
    if (!session || this.isTransferring()) return;
    this.isTransferring.set(true);
    this.attendedConnected.set(false);
    this.softphone.initiateBlindTransferToQueue(
      session.contactId,
      event.queueId,
      event.displayName,
      () => this.isTransferring.set(false),
    );
  }

  protected formatSeconds(total: number): string {
    const h = Math.floor(total / 3600);
    const m = Math.floor((total % 3600) / 60);
    const s = total % 60;
    if (h > 0) {
      return `${this.pad(h)}:${this.pad(m)}:${this.pad(s)}`;
    }
    return `${this.pad(m)}:${this.pad(s)}`;
  }

  private pad(n: number): string {
    return n.toString().padStart(2, '0');
  }

  protected trackSession(_: number, s: CallSession): string {
    return s.contactId;
  }
}
