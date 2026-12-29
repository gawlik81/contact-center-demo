import { HttpErrorResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import de from '../../../../../public/i18n/de.json';
import en from '../../../../../public/i18n/en.json';
import pl from '../../../../../public/i18n/pl.json';
import uk from '../../../../../public/i18n/uk.json';
import { environment } from '../../../../environments/environment';
import { errorHandlerInterceptor } from '../../../core/interceptors/error-handler.interceptor';
import { NotificationService } from '../../../core/services/notification.service';
import { MobileAppSettings } from '../tenant.model';
import { MobileAppSettingsComponent } from './mobile-app-settings.component';

const base = `${environment.apiUrl}/tenants/t1`;

const settings = (over: Partial<MobileAppSettings> = {}): MobileAppSettings => ({
  mobileAppEnabled: true,
  mobileRingTimeoutSeconds: 30,
  mobilePresenceMaxSilenceMinutes: 480,
  mobileAfterContactSeconds: 30,
  ...over,
});

describe('MobileAppSettingsComponent (FE-219)', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<MobileAppSettingsComponent>;
  let toasts: { success: ReturnType<typeof vi.fn>; error: ReturnType<typeof vi.fn> };

  beforeEach(() => {
    toasts = { success: vi.fn(), error: vi.fn() };
    TestBed.configureTestingModule({
      imports: [
        TranslocoTestingModule.forRoot({
          langs: { pl } as never,
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        provideHttpClient(withInterceptors([errorHandlerInterceptor])),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: { ...toasts, warning: vi.fn() } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function create(showDisabledNotice = false): void {
    fixture = TestBed.createComponent(MobileAppSettingsComponent);
    fixture.componentRef.setInput('tenantId', 't1');
    fixture.componentRef.setInput('showDisabledNotice', showDisabledNotice);
    fixture.detectChanges();
  }

  function load(over: Partial<MobileAppSettings> = {}): void {
    create();
    http.expectOne(`${base}/config`).flush(settings(over));
    fixture.detectChanges();
  }

  const el = () => fixture.nativeElement as HTMLElement;
  const input = (key: string) => el().querySelector<HTMLInputElement>(`#mobile-${key}`)!;
  const button = (key: string) => input(key).closest('form')!.querySelector('button')!;
  const isBlocked = (key: string) => button(key).getAttribute('aria-disabled') === 'true';
  const message = (key: string) =>
    el().querySelector(`#mobile-${key}-message`)!.textContent!.trim();

  function type(key: string, value: string): void {
    input(key).value = value;
    input(key).dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function submit(key: string): void {
    input(key).closest('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
  }

  it('renders the current values, units and a readable silence limit', () => {
    load();
    expect(input('ring').value).toBe('30');
    expect(input('silence').value).toBe('480');
    expect(input('afterContact').value).toBe('30');
    expect(message('silence')).toBe('To 8 h');
    for (const key of ['ring', 'silence', 'afterContact']) {
      expect(isBlocked(key)).toBe(true);
    }

    type('silence', '90');
    expect(message('silence')).toBe('To 1 h 30 min');
    type('afterContact', '90');
    expect(message('afterContact')).toBe('To 1 min 30 s');
  });

  it.each([
    ['ring', '9', '61', '10', '60'],
    ['silence', '14', '1441', '15', '1440'],
    ['afterContact', '-1', '601', '0', '600'],
  ])('validates the range of %s and sends nothing', (key, below, above, min, max) => {
    load();
    const expected = `Podaj liczbę całkowitą od ${min} do ${max}.`;
    for (const value of [below, above, '20.5', '']) {
      type(key, value);
      submit(key);
      expect(message(key)).toBe(expected);
      expect(input(key).getAttribute('aria-invalid')).toBe('true');
    }
    type(key, max);
    expect(input(key).getAttribute('aria-invalid')).toBeNull();
    type(key, min);
    expect(input(key).getAttribute('aria-invalid')).toBeNull();
  });

  it.each([
    ['ring', 'mobile-ring-timeout', 'mobileRingTimeoutSeconds', 45],
    ['silence', 'mobile-presence-max-silence', 'mobilePresenceMaxSilenceMinutes', 60],
    ['afterContact', 'mobile-after-contact-seconds', 'mobileAfterContactSeconds', 0],
  ])('saves %s alone to its own endpoint', (key, path, field, value) => {
    load();
    const others = ['ring', 'silence', 'afterContact'].filter((k) => k !== key);
    type(others[0], '50');
    type(key, String(value));
    submit(key);

    const request = http.expectOne(`${base}/${path}`);
    expect(request.request.method).toBe('PATCH');
    expect(request.request.body).toEqual({ [field]: value });
    expect(isBlocked(key)).toBe(true);
    request.flush(settings({ [field]: value }));
    fixture.detectChanges();

    expect(input(key).value).toBe(String(value));
    expect(isBlocked(key)).toBe(true);
    expect(toasts.success).toHaveBeenCalledTimes(1);
    // The unsaved edit of another setting survives.
    expect(input(others[0]).value).toBe('50');
    expect(isBlocked(others[0])).toBe(false);
  });

  const ringUrl = `${base}/mobile-ring-timeout`;

  it('keeps a value typed while the save is in flight', () => {
    load();
    type('ring', '45');
    submit('ring');
    const request = http.expectOne(ringUrl);
    type('ring', '50');
    request.flush(settings({ mobileRingTimeoutSeconds: 45 }));
    fixture.detectChanges();

    expect(input('ring').value).toBe('50');
    expect(isBlocked('ring')).toBe(false);
    expect(fixture.componentInstance.hasUnsavedChanges()).toBe(true);
  });

  it('does not pin a 422 for the sent value on one typed meanwhile', () => {
    load();
    type('ring', '45');
    submit('ring');
    const request = http.expectOne(ringUrl);
    type('ring', '50');
    request.flush({ detail: 'zla wartosc' }, { status: 422, statusText: 'x' });
    fixture.detectChanges();

    expect(message('ring')).toBe('');
    expect(input('ring').getAttribute('aria-invalid')).toBeNull();
  });

  it('sends one request on a double submit and keeps the button focusable', () => {
    load();
    type('ring', '45');
    document.body.appendChild(el());
    button('ring').focus();
    submit('ring');
    submit('ring');

    expect(button('ring').disabled).toBe(false);
    expect(document.activeElement).toBe(button('ring'));
    // While saving, the visible "saving" text is the accessible name.
    expect(button('ring').getAttribute('aria-label')).toBeNull();
    expect(button('ring').textContent!.trim()).toBe(pl.common.saving);
    http.expectOne(ringUrl).flush(settings({ mobileRingTimeoutSeconds: 45 }));
    fixture.detectChanges();
    expect(button('ring').getAttribute('aria-label')).toBe(pl.mobileApp.ring.save);
    el().remove();
  });

  it('serializes saves across rows', () => {
    load();
    type('ring', '45');
    type('silence', '60');
    submit('ring');
    expect(isBlocked('silence')).toBe(true);
    submit('silence');
    const first = http.expectOne(ringUrl);
    http.expectNone(`${base}/mobile-presence-max-silence`);

    first.flush(settings({ mobileRingTimeoutSeconds: 45 }));
    fixture.detectChanges();
    expect(isBlocked('silence')).toBe(false);
    submit('silence');
    http
      .expectOne(`${base}/mobile-presence-max-silence`)
      .flush(settings({ mobilePresenceMaxSilenceMinutes: 60 }));
  });

  it('saves nothing while the host locks it', () => {
    load();
    fixture.componentRef.setInput('locked', true);
    type('ring', '45');
    expect(isBlocked('ring')).toBe(true);
    submit('ring');
    http.expectNone(ringUrl);
  });

  it('explains 0 s of after-call work', () => {
    load({ mobileAfterContactSeconds: 0 });
    expect(message('afterContact')).toBe('Agent jest od razu „Dostępny”');
  });

  it('shows the server 422 message at its own field and keeps the typed value', () => {
    load();
    type('ring', '45');
    submit('ring');
    http
      .expectOne(`${base}/mobile-ring-timeout`)
      .flush(
        { errors: { mobileRingTimeoutSeconds: 'poza zakresem 10-60' } },
        { status: 422, statusText: 'Unprocessable Entity' },
      );
    fixture.detectChanges();

    expect(message('ring')).toBe('poza zakresem 10-60');
    expect(input('ring').value).toBe('45');
    expect(input('ring').getAttribute('aria-invalid')).toBe('true');
    expect(message('silence')).toBe('To 8 h');
    expect(toasts.error).not.toHaveBeenCalled();

    type('ring', '40');
    expect(message('ring')).toBe('');
  });

  it.each([
    [403, pl.common.errorForbidden],
    [0, pl.common.errorNetwork],
    [500, pl.mobileApp.errors.save],
  ])('shows one inline message for a failed save (%i)', (status, text) => {
    load();
    type('ring', '45');
    submit('ring');
    const request = http.expectOne(`${base}/mobile-ring-timeout`);
    if (status === 0) request.error(new ProgressEvent('error'));
    else request.flush({}, { status, statusText: 'x' } as Partial<HttpErrorResponse> as never);
    fixture.detectChanges();

    expect(message('ring')).toBe(text);
    expect(input('ring').value).toBe('45');
    expect(isBlocked('ring')).toBe(false);
    expect(toasts.error).not.toHaveBeenCalled();
  });

  it('shows a load failure with a retry', () => {
    create();
    http.expectOne(`${base}/config`).flush({}, { status: 403, statusText: 'Forbidden' });
    fixture.detectChanges();
    expect(el().querySelector('[role="alert"]')!.textContent).toContain(pl.common.errorForbidden);

    el().querySelector<HTMLButtonElement>('.mobile__button')!.click();
    http.expectOne(`${base}/config`).flush(settings());
    fixture.detectChanges();
    expect(input('ring').value).toBe('30');
  });

  it('renders nothing when the tenant has no mobile app', () => {
    load({ mobileAppEnabled: false });
    expect(el().textContent!.trim()).toBe('');
  });

  it('says so instead on the standalone page', () => {
    create(true);
    http.expectOne(`${base}/config`).flush(settings({ mobileAppEnabled: false }));
    fixture.detectChanges();
    expect(el().textContent).toContain(pl.mobileApp.disabled);
    expect(el().querySelector('input')).toBeNull();
  });

  it('has the same copy keys in pl, en, de and uk', () => {
    const keys = (node: object, prefix = ''): string[] =>
      Object.entries(node).flatMap(([k, v]) =>
        typeof v === 'string' ? [prefix + k] : keys(v as object, `${prefix}${k}.`),
      );
    for (const other of [en, de, uk]) {
      expect(other.mobileApp.unsaved.message).toBeTruthy();
      expect(keys(other.mobileApp)).toEqual(keys(pl.mobileApp));
      expect(other.nav.settingsMobileApp).toBeTruthy();
    }
  });
});
