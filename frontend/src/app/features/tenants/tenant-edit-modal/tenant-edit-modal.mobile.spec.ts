import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { of } from 'rxjs';
import pl from '../../../../../public/i18n/pl.json';
import { environment } from '../../../../environments/environment';
import { TwilioConfigService } from '../../supervisor/services/twilio-config.service';
import { Tenant } from '../tenant.model';
import { TenantEditModalComponent } from './tenant-edit-modal.component';

// jsdom does not implement HTMLDialogElement.showModal/close.
beforeAll(() => {
  HTMLDialogElement.prototype.showModal = function (this: HTMLDialogElement) {
    this.setAttribute('open', '');
  };
  HTMLDialogElement.prototype.close = function (this: HTMLDialogElement) {
    this.removeAttribute('open');
  };
});

const url = `${environment.apiUrl}/tenants/t1`;

const tenant: Tenant = {
  id: 't1',
  name: 'Acme',
  status: 'ACTIVE',
  config: { max_agents: 10, max_queues: 5, max_campaigns: 3 },
  aiAgentsEnabled: false,
  createdAt: '2026-01-01T00:00:00Z',
};

describe('Tenant edit modal: mobile-app section (FE-219)', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<TenantEditModalComponent>;
  let saved: ReturnType<typeof vi.fn<() => void>>;
  let cancelled: ReturnType<typeof vi.fn<() => void>>;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [
        TranslocoTestingModule.forRoot({
          langs: { pl } as never,
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: TwilioConfigService,
          useValue: {
            getTelephonyFeatures: () => of({ perTenantCallbackUrlEnabled: false }),
            updateTwilioConfig: () => of({}),
          },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);

    fixture = TestBed.createComponent(TenantEditModalComponent);
    fixture.componentRef.setInput('tenant', tenant);
    saved = vi.fn<() => void>();
    cancelled = vi.fn<() => void>();
    fixture.componentInstance.saved.subscribe(saved);
    fixture.componentInstance.cancelled.subscribe(cancelled);
    fixture.detectChanges();
    http.expectOne(`${url}/config`).flush({
      mobileAppEnabled: true,
      mobileRingTimeoutSeconds: 30,
      mobilePresenceMaxSilenceMinutes: 480,
      mobileAfterContactSeconds: 30,
    });
    // The name has an async validator on a 500 ms timer; it is not under test here.
    fixture.componentInstance.nameCtrl.clearAsyncValidators();
    fixture.componentInstance.nameCtrl.updateValueAndValidity();
    fixture.detectChanges();
  });

  afterEach(() => http.verify());

  const el = () => fixture.nativeElement as HTMLElement;
  const ring = () => el().querySelector<HTMLInputElement>('#mobile-ring')!;
  const confirmDialog = () => el().querySelector<HTMLDialogElement>('dialog.confirm-dialog');

  function typeRing(value: string): void {
    ring().value = value;
    ring().dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function submitMain(): void {
    el().querySelector<HTMLButtonElement>('.btn-save')!.click();
    fixture.detectChanges();
  }

  function answer(selector: string): void {
    confirmDialog()!.querySelector<HTMLButtonElement>(selector)!.click();
    fixture.detectChanges();
  }

  it('saves the tenant directly when the mobile values are untouched', () => {
    submitMain();
    expect(confirmDialog()).toBeNull();
    const request = http.expectOne(url);
    expect(Object.keys(request.request.body)).toEqual(['name', 'status', 'limits']);
    request.flush(tenant);
    expect(saved).toHaveBeenCalledTimes(1);
  });

  it('keeps an invalid mobile value out of the main form validity', () => {
    typeRing('900');
    expect(fixture.componentInstance.form.valid).toBe(true);
    expect(fixture.componentInstance.isSaveDisabled).toBe(false);
  });

  it('asks before the footer save drops an unsaved mobile value', () => {
    typeRing('45');
    submitMain();
    expect(confirmDialog()!.textContent).toContain(pl.mobileApp.unsaved.message);
    http.expectNone(url);

    answer('.btn-secondary');
    expect(confirmDialog()).toBeNull();
    expect(ring().value).toBe('45');
    expect(saved).not.toHaveBeenCalled();

    submitMain();
    answer('.btn-danger');
    http.expectOne(url).flush(tenant);
    expect(saved).toHaveBeenCalledTimes(1);
  });

  it('asks while a mobile save is in flight', () => {
    typeRing('45');
    ring().closest('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    const request = http.expectOne(`${url}/mobile-ring-timeout`);

    submitMain();
    expect(confirmDialog()).not.toBeNull();
    answer('.btn-secondary');
    request.flush({ mobileAppEnabled: true, mobileRingTimeoutSeconds: 45 });
    fixture.detectChanges();

    submitMain();
    expect(confirmDialog()).toBeNull();
    http.expectOne(url).flush(tenant);
  });

  it('blocks mobile saves while the tenant itself is being saved', () => {
    submitMain();
    const main = http.expectOne(url);
    typeRing('45');
    ring().closest('form')!.dispatchEvent(new Event('submit'));
    http.expectNone(`${url}/mobile-ring-timeout`);
    main.flush(tenant);
  });

  it('cancels without asking', () => {
    typeRing('45');
    el().querySelector<HTMLButtonElement>('.btn-cancel')!.click();
    expect(cancelled).toHaveBeenCalledTimes(1);
  });
});
