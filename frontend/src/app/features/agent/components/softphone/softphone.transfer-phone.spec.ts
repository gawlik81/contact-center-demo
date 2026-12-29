import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpClient } from '@angular/common/http';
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

describe('SoftphoneComponent transfer to a phone number', () => {
  let fixture: ComponentFixture<SoftphoneComponent>;

  const el = <T extends Element>(selector: string) =>
    fixture.nativeElement.querySelector(selector) as T;
  const input = () => el<HTMLInputElement>('#transfer-target');
  const submit = () => el<HTMLButtonElement>('.softphone__transfer-submit');

  async function type(value: string): Promise<void> {
    input().value = value;
    input().dispatchEvent(new Event('input'));
    await fixture.whenStable();
  }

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
        { provide: HttpClient, useValue: {} },
        { provide: CallLifecycleService, useValue: { rejectRingingCall: vi.fn() } },
      ],
    });
    await TestBed.compileComponents();
    await firstValueFrom(TestBed.inject(TranslocoService).load('pl'));
    TestBed.inject(SoftphoneService).session.set({
      contactId: 'c-1',
      customerName: 'Jan',
      customerPhone: '+15550100',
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
      customerIdentifier: '+15550100',
      status: 'ACTIVE',
      isActive: true,
      startedAt: new Date(),
      direction: 'INBOUND',
    });
    await fixture.whenStable();
    (fixture.componentInstance as unknown as { openTransferView(): void }).openTransferView();
    await fixture.whenStable();
  });

  it.each([
    '600',
    '15550100',
    '+1 555 0100',
    '+15550100 ',
    '+05550100',
    '+155501',
    '+1555010012345678',
  ])('rejects %j, as the backend would', async (value) => {
    await type(value);
    expect(submit().disabled).toBe(true);
    expect(input().getAttribute('aria-invalid')).toBe('true');
  });

  it.each(['+1555010', '+155501001234567'])('accepts %j', async (value) => {
    await type(value);
    expect(submit().disabled).toBe(false);
    expect(input().getAttribute('aria-invalid')).toBe('false');
  });
});
