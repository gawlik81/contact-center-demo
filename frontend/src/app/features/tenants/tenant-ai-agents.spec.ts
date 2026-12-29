import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { of } from 'rxjs';
import pl from '../../../../public/i18n/pl.json';
import { environment } from '../../../environments/environment';
import { TwilioConfigService } from '../supervisor/services/twilio-config.service';
import { TenantAddModalComponent } from './tenant-add-modal/tenant-add-modal.component';
import { TenantEditModalComponent } from './tenant-edit-modal/tenant-edit-modal.component';
import { TenantListComponent } from './tenant-list/tenant-list.component';
import { Tenant } from './tenant.model';

// jsdom does not implement HTMLDialogElement.showModal/close.
beforeAll(() => {
  HTMLDialogElement.prototype.showModal = function (this: HTMLDialogElement) {
    this.setAttribute('open', '');
  };
  HTMLDialogElement.prototype.close = function (this: HTMLDialogElement) {
    this.removeAttribute('open');
  };
});

const tenant = (aiAgentsEnabled: boolean): Tenant => ({
  id: 't1',
  name: 'Acme',
  status: 'ACTIVE',
  config: { max_agents: 10, max_queues: 5, max_campaigns: 3 },
  aiAgentsEnabled,
  createdAt: '2026-01-01T00:00:00Z',
});

const url = `${environment.apiUrl}/tenants`;

describe('Tenant "AI agents" entitlement (FE-195)', () => {
  let http: HttpTestingController;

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
  });

  afterEach(() => http.verify());

  const el = (f: ComponentFixture<unknown>) => f.nativeElement as HTMLElement;
  const toggle = (f: ComponentFixture<unknown>) =>
    el(f).querySelector<HTMLInputElement>('input[role="switch"]')!;
  const confirmDialog = (f: ComponentFixture<unknown>) =>
    el(f).querySelector<HTMLDialogElement>('dialog.confirm-dialog');

  describe('edit modal', () => {
    let fixture: ComponentFixture<TenantEditModalComponent>;
    let saved: ReturnType<typeof vi.fn<() => void>>;

    function open(enabled: boolean): void {
      fixture = TestBed.createComponent(TenantEditModalComponent);
      fixture.componentRef.setInput('tenant', tenant(enabled));
      saved = vi.fn<() => void>();
      fixture.componentInstance.saved.subscribe(saved);
      fixture.detectChanges();
      // The mobile-app section (FE-219) loads on its own; off here, so it renders nothing.
      http.expectOne(`${url}/t1/config`).flush({ mobileAppEnabled: false });
      // The name has an async validator on a 500 ms timer; it is not under test here.
      fixture.componentInstance.nameCtrl.clearAsyncValidators();
      fixture.componentInstance.nameCtrl.updateValueAndValidity();
    }

    function submit(): void {
      fixture.componentInstance.onSubmit();
      fixture.detectChanges();
    }

    function click(selector: string): void {
      confirmDialog(fixture)!.querySelector<HTMLButtonElement>(selector)!.click();
      fixture.detectChanges();
    }

    it('reflects the value from the API', () => {
      open(true);
      expect(toggle(fixture).checked).toBe(true);
    });

    it('enables without confirmation and sends the new value', () => {
      open(false);
      toggle(fixture).click();
      submit();

      expect(confirmDialog(fixture)).toBeNull();
      const req = http.expectOne(`${url}/t1`);
      expect(req.request.method).toBe('PATCH');
      expect(req.request.body.aiAgentsEnabled).toBe(true);
      req.flush(tenant(true));
      expect(saved).toHaveBeenCalledTimes(1);
    });

    it('omits the field when it was not changed', () => {
      open(true);
      submit();

      expect(http.expectOne(`${url}/t1`).request.body).not.toHaveProperty('aiAgentsEnabled');
    });

    it('asks before disabling and sends nothing until confirmed', () => {
      open(true);
      toggle(fixture).click();
      submit();

      expect(confirmDialog(fixture)!.textContent).toContain('Acme');
      http.expectNone(`${url}/t1`);

      click('.btn-danger');

      expect(confirmDialog(fixture)).toBeNull();
      expect(http.expectOne(`${url}/t1`).request.body.aiAgentsEnabled).toBe(false);
    });

    it('restores the switch when the confirmation is cancelled', () => {
      open(true);
      toggle(fixture).click();
      submit();
      click('.btn-secondary');

      expect(toggle(fixture).checked).toBe(true);
      http.expectNone(`${url}/t1`);
    });

    it('leaves Escape to the confirmation instead of closing the modal', () => {
      open(true);
      const cancelled = vi.fn();
      fixture.componentInstance.cancelled.subscribe(cancelled);
      toggle(fixture).click();
      submit();

      const event = new KeyboardEvent('keydown', { key: 'Escape', cancelable: true });
      document.dispatchEvent(event);

      expect(event.defaultPrevented).toBe(false);
      expect(cancelled).not.toHaveBeenCalled();
    });

    it('restores the switch on the native cancel of the confirmation', () => {
      open(true);
      toggle(fixture).click();
      submit();

      confirmDialog(fixture)!.dispatchEvent(new Event('cancel', { cancelable: true }));
      fixture.detectChanges();

      expect(confirmDialog(fixture)).toBeNull();
      expect(toggle(fixture).checked).toBe(true);
    });

    it('closes the modal on Escape when no confirmation is open', () => {
      open(true);
      const cancelled = vi.fn<() => void>();
      fixture.componentInstance.cancelled.subscribe(cancelled);

      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', cancelable: true }));

      expect(cancelled).toHaveBeenCalledTimes(1);
    });

    it('omits the field when the switch is toggled twice', () => {
      open(true);
      toggle(fixture).click();
      toggle(fixture).click();
      submit();

      expect(confirmDialog(fixture)).toBeNull();
      expect(http.expectOne(`${url}/t1`).request.body).not.toHaveProperty('aiAgentsEnabled');
    });

    it('keeps the choice after a failed disable, so a retry confirms and sends it again', () => {
      open(true);
      toggle(fixture).click();
      submit();
      click('.btn-danger');

      http.expectOne(`${url}/t1`).flush({}, { status: 500, statusText: 'Server Error' });
      fixture.detectChanges();

      expect(toggle(fixture).checked).toBe(false);
      expect(saved).not.toHaveBeenCalled();

      submit();
      http.expectNone(`${url}/t1`);
      click('.btn-danger');

      expect(http.expectOne(`${url}/t1`).request.body.aiAgentsEnabled).toBe(false);
    });
  });

  describe('add modal', () => {
    it.each([false, true])('creates a tenant with aiAgentsEnabled=%s', (enable) => {
      const fixture = TestBed.createComponent(TenantAddModalComponent);
      fixture.detectChanges();
      fixture.componentInstance.open();
      fixture.detectChanges();
      expect(toggle(fixture).checked).toBe(false);

      const name = fixture.componentInstance.nameCtrl;
      name.clearAsyncValidators();
      name.setValue('Acme');
      if (enable) toggle(fixture).click();
      fixture.componentInstance.onSubmit();

      const req = http.expectOne(url);
      expect(req.request.body.aiAgentsEnabled).toBe(enable);
    });
  });

  it('shows the entitlement state in the list', () => {
    const fixture = TestBed.createComponent(TenantListComponent);
    fixture.detectChanges();
    http
      .expectOne((r) => r.url === url)
      .flush({
        content: [tenant(true), { ...tenant(false), id: 't2' }],
        totalElements: 2,
        totalPages: 1,
        size: 20,
        number: 0,
      });
    fixture.detectChanges();

    const badges = [...el(fixture).querySelectorAll('.ai-badge')];
    expect(badges.map((b) => b.textContent!.trim())).toEqual(['Włączeni', 'Wyłączeni']);
  });
});
