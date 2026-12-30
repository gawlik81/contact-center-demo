import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TranslocoService, TranslocoTestingModule } from '@jsverse/transloco';
import { Subject, firstValueFrom } from 'rxjs';
import pl from '../../../../../../public/i18n/pl.json';
import { AuthService } from '../../../../core/services/auth.service';
import { NotificationService } from '../../../../core/services/notification.service';
import { WebSocketService } from '../../../../core/services/websocket.service';
import { CallLifecycleService } from '../../services/call-lifecycle.service';
import { SoftphoneService } from '../../services/softphone.service';
import { CallSession } from '../../models/call-session.model';
import { SoftphoneComponent } from './softphone.component';

describe('SoftphoneComponent while call actions wait for the server (FE-221)', () => {
  let fixture: ComponentFixture<SoftphoneComponent>;
  let softphone: SoftphoneService;
  let http: HttpTestingController;

  const el = <T extends Element>(selector: string) =>
    fixture.nativeElement.querySelector(selector) as T;
  const req = (suffix: string) => http.expectOne((r) => r.url.endsWith(suffix));
  const stable = () => fixture.whenStable();

  beforeEach(async () => {
    TestBed.configureTestingModule({
      imports: [
        SoftphoneComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl } as never,
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        {
          provide: WebSocketService,
          useValue: { events$: new Subject(), connectionState: signal('CONNECTED') },
        },
        { provide: AuthService, useValue: { currentTenantId: signal('t-1') } },
        { provide: NotificationService, useValue: { info: vi.fn(), error: vi.fn() } },
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: CallLifecycleService, useValue: { rejectRingingCall: vi.fn() } },
      ],
    });
    await TestBed.compileComponents();
    await firstValueFrom(TestBed.inject(TranslocoService).load('pl'));
    softphone = TestBed.inject(SoftphoneService);
    http = TestBed.inject(HttpTestingController);
    softphone.session.set({
      contactId: 'c-1',
      customerName: 'Jan',
      customerPhone: '+48XXXXXXXXX',
      queueName: '',
      state: 'ACTIVE',
      startedAt: new Date(),
      duration: 0,
      isMuted: false,
      holdStartedAt: null,
      holdDuration: 0,
      transferTarget: null,
    } satisfies CallSession);

    fixture = TestBed.createComponent(SoftphoneComponent);
    fixture.componentRef.setInput('tab', {
      id: 'tab-1',
      type: 'PHONE',
      contactId: 'c-1',
      customerName: 'Jan',
      customerIdentifier: '+48XXXXXXXXX',
      status: 'ACTIVE',
      isActive: true,
      startedAt: new Date(),
      direction: 'INBOUND',
    });
    await stable();
  });

  afterEach(() => softphone.ngOnDestroy());

  it('marks "Rozłącz" busy, keeping it focusable, until the server answers', async () => {
    const hangup = el<HTMLButtonElement>('.softphone__hangup-btn');
    hangup.click();
    await stable();
    expect(hangup.getAttribute('aria-disabled')).toBe('true');
    expect(hangup.disabled).toBe(false);

    req('/calls/c-1/hangup').flush({}, { status: 502, statusText: 'e' });
    await stable();
    expect(el('.softphone__hangup-btn')).toBe(hangup);
    expect(hangup.getAttribute('aria-disabled')).toBe('false');
  });

  const startConsultation = async () => {
    softphone.initiateAttendedTransfer('+48XXXXXXXXX');
    req('/calls/c-1/transfer').flush({ secondLegCallId: 'leg-2' });
    softphone.markConsultAnswered();
    await stable();
  };
  const complete = () => el<HTMLButtonElement>('.softphone__transfer-submit--complete');

  it('shows and announces "Rozłączanie…" while the hang-up waits', async () => {
    const status = el<HTMLElement>('[data-testid="hangup-status"]');
    expect(status.getAttribute('role')).toBe('status');
    expect(status.textContent!.trim()).toBe('');

    el<HTMLButtonElement>('.softphone__hangup-btn').click();
    await stable();
    expect(status.textContent!.trim()).toBe(pl.agent.softphone.hangingUp);
    expect(status.classList).not.toContain('sr-only');

    req('/calls/c-1/hangup').flush({}, { status: 502, statusText: 'e' });
    await stable();
    expect(status.textContent!.trim()).toBe('');
  });

  it('keeps focus on "Przekaż" during the bridge and explains a lost response', async () => {
    await startConsultation();
    const button = complete();
    button.click();
    button.click();
    await stable();
    expect(button.disabled).toBe(false);
    expect(button.getAttribute('aria-disabled')).toBe('true');
    expect(button.getAttribute('aria-busy')).toBe('true');

    req('/calls/c-1/bridge/leg-2').error(new ProgressEvent('error'));
    await stable();
    expect(complete()).toBe(button);
    expect(button.getAttribute('aria-disabled')).toBe('false');
    expect(el('.softphone__transferring-warning').textContent!.trim()).toBe(
      pl.agent.softphone.bridgeUnconfirmedHint,
    );
  });

  it('does not offer "Przekaż" for the next consultation before it is answered', async () => {
    await startConsultation();
    softphone.restoreToActiveAfterConsultCancel();
    softphone.initiateAttendedTransfer('+48XXXXXXXXX');
    req('/calls/c-1/transfer').flush({ secondLegCallId: 'leg-3' });
    await stable();

    expect(complete()).toBeNull();
  });

  it('keeps "Przekaż" available after a failed cancel', async () => {
    softphone.initiateAttendedTransfer('+48XXXXXXXXX');
    req('/calls/c-1/transfer').flush({ secondLegCallId: 'leg-2' });
    softphone.markConsultAnswered();
    await stable();

    el<HTMLButtonElement>('.softphone__transfer-submit--cancel').click();
    await stable();
    expect(complete().getAttribute('aria-disabled')).toBe('true');

    req('/calls/leg-2/hangup').flush({}, { status: 502, statusText: 'e' });
    await stable();
    expect(complete().getAttribute('aria-disabled')).toBe('false');
  });
});
