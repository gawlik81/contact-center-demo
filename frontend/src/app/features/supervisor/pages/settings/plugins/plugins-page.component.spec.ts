import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { errorHandlerInterceptor } from '../../../../../core/interceptors/error-handler.interceptor';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { of, throwError } from 'rxjs';
import { PluginsPageComponent } from './plugins-page.component';
import { PluginAdminService } from '../../../../plugins/services/plugin-admin.service';
import { NotificationService } from '../../../../../core/services/notification.service';
import {
  PluginVersionDto,
  TenantPluginInstallationDto,
} from '../../../../plugins/models/plugin.model';

const mockVersion: PluginVersionDto = {
  id: 'v1',
  pluginId: 'p1',
  pluginKey: 'crm-sync',
  displayName: 'CRM Sync',
  vendor: 'ACME',
  version: '1.0.0',
  sdkVersion: '1.0',
  status: 'VALIDATED',
  validationErrors: null,
  permissions: [],
  uploadedByUserId: 'u1',
  uploadedAt: '2026-01-01T10:00:00Z',
};

const LABEL_PL = 'Zastąp istniejącą wersję (overwrite)';
const CONFLICT_PL = 'Ta wersja pluginu jest już wgrana dla tego tenanta.';
const CONFLICT_HINT_PL =
  'Włącz opcję „Zastąp istniejącą wersję”, aby ją nadpisać, albo zwiększ numer wersji w manifeście pluginu i wgraj go ponownie.';
const UPLOAD_ERROR_PL = 'Nie udało się wgrać pliku pluginu.';

function jarFile(): File {
  return new File(['jar-content'], 'crm-sync.jar', { type: 'application/java-archive' });
}

function jarEvent(file: File): Event {
  return { target: { files: [file], value: '' } } as unknown as Event;
}

describe('PluginsPageComponent – overwrite upload', () => {
  let fixture: ComponentFixture<PluginsPageComponent>;
  let component: PluginsPageComponent;

  let uploadJarSpy: ReturnType<typeof vi.fn>;
  let errorSpy: ReturnType<typeof vi.fn>;

  beforeEach(async () => {
    uploadJarSpy = vi.fn().mockReturnValue(of(mockVersion));
    errorSpy = vi.fn();

    await TestBed.configureTestingModule({
      imports: [
        PluginsPageComponent,
        TranslocoTestingModule.forRoot({
          langs: {
            pl: {
              supervisor: {
                settings: {
                  plugins: {
                    overwriteLabel: LABEL_PL,
                    overwriteHint: 'Dotyczy wgrania wersji o tym samym numerze.',
                    errorConflict: CONFLICT_PL,
                    errorConflictHint: CONFLICT_HINT_PL,
                    errorUpload: UPLOAD_ERROR_PL,
                  },
                },
              },
            },
          },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        {
          provide: PluginAdminService,
          useValue: {
            listInstallations: () => of([]),
            listCatalog: () => of([]),
            uploadJar: uploadJarSpy,
          },
        },
        {
          provide: NotificationService,
          useValue: { success: vi.fn(), error: errorSpy, warning: vi.fn(), info: vi.fn() },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(PluginsPageComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  function overwriteInput(): HTMLInputElement {
    return fixture.nativeElement.querySelector('#pp-overwrite-toggle') as HTMLInputElement;
  }

  function toggleOverwrite(checked: boolean): void {
    const input = overwriteInput();
    input.checked = checked;
    input.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  function conflictAlert(): HTMLElement | null {
    return fixture.nativeElement.querySelector('[role="alert"]');
  }

  it('przełącznik overwrite jest domyślnie wyłączony', () => {
    expect(component.overwriteEnabled()).toBe(false);
    expect(overwriteInput().checked).toBe(false);
  });

  it('etykieta jest powiązana z checkboxem przełącznika', () => {
    const label = overwriteInput().closest('label');
    expect(label?.textContent?.trim()).toBe(LABEL_PL);
    expect(overwriteInput().getAttribute('aria-describedby')).toBe('pp-overwrite-hint');
  });

  it('upload przy wyłączonym przełączniku wywołuje uploadJar z overwrite=false', () => {
    const file = jarFile();
    component.onFileSelected(jarEvent(file));

    expect(uploadJarSpy).toHaveBeenCalledTimes(1);
    expect(uploadJarSpy).toHaveBeenCalledWith(file, false);
  });

  it('po włączeniu przełącznika upload wywołuje uploadJar z overwrite=true', () => {
    toggleOverwrite(true);
    expect(component.overwriteEnabled()).toBe(true);

    const file = jarFile();
    component.onFileSelected(jarEvent(file));

    expect(uploadJarSpy).toHaveBeenCalledWith(file, true);
  });

  it('409 przy overwrite=false pokazuje inline podpowiedź, nie włącza przełącznika i nie toastuje', () => {
    uploadJarSpy.mockReturnValueOnce(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 409,
            error: { detail: 'Wersja 1.0.0 pluginu crm-sync jest już wgrana' },
          }),
      ),
    );

    component.onFileSelected(jarEvent(jarFile()));
    fixture.detectChanges();

    const alert = conflictAlert();
    expect(alert).not.toBeNull();
    expect(alert?.textContent).toContain(CONFLICT_PL);
    expect(alert?.textContent).toContain(CONFLICT_HINT_PL);
    expect(component.overwriteEnabled()).toBe(false);
    expect(overwriteInput().checked).toBe(false);
    expect(errorSpy).not.toHaveBeenCalled();
  });

  it('po konflikcie włączenie przełącznika i ponowny upload czyści komunikat konfliktu', () => {
    uploadJarSpy.mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.onFileSelected(jarEvent(jarFile()));
    fixture.detectChanges();
    expect(conflictAlert()).not.toBeNull();

    toggleOverwrite(true);
    component.onFileSelected(jarEvent(jarFile()));
    fixture.detectChanges();

    expect(uploadJarSpy).toHaveBeenLastCalledWith(expect.any(File), true);
    expect(conflictAlert()).toBeNull();
  });

  it('409 przy włączonym overwrite jest zwykłym błędem (toast), bez podpowiedzi konfliktu', () => {
    toggleOverwrite(true);
    uploadJarSpy.mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 409 })));

    component.onFileSelected(jarEvent(jarFile()));
    fixture.detectChanges();

    expect(conflictAlert()).toBeNull();
    expect(errorSpy).toHaveBeenCalledWith(UPLOAD_ERROR_PL);
  });

  it('błąd inny niż 409 pokazuje zwykły toast błędu uploadu', () => {
    uploadJarSpy.mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })));

    component.onFileSelected(jarEvent(jarFile()));
    fixture.detectChanges();

    expect(conflictAlert()).toBeNull();
    expect(errorSpy).toHaveBeenCalledWith(UPLOAD_ERROR_PL);
  });
});

describe('PluginsPageComponent – toggle enable/disable, rollback, permissions', () => {
  const SERVER_ERROR = 'Błąd serwera, spróbuj ponownie.';

  function installation(
    id: string,
    enabled: boolean,
    installedAt = '2026-01-01T10:00:00Z',
  ): TenantPluginInstallationDto {
    return {
      id,
      tenantId: 't1',
      pluginVersionId: `pv-${id}`,
      pluginKey: 'crm-sync',
      displayName: 'CRM Sync',
      version: '1.0.0',
      enabled,
      grantedPermissions: [],
      healthStatus: 'HEALTHY',
      consecutiveFailureCount: 0,
      manualActions: [],
      uiPanels: [],
      installedByUserId: 'u1',
      installedAt,
      updatedAt: installedAt,
      configuredKeys: [],
    };
  }

  let fixture: ComponentFixture<PluginsPageComponent>;
  let component: PluginsPageComponent;
  let httpMock: HttpTestingController;
  let errorSpy: ReturnType<typeof vi.fn>;
  let warningSpy: ReturnType<typeof vi.fn>;
  let successSpy: ReturnType<typeof vi.fn>;

  /** Real PluginAdminService + real global error interceptor, only HTTP is mocked. */
  async function setup(items: TenantPluginInstallationDto[]): Promise<void> {
    errorSpy = vi.fn();
    warningSpy = vi.fn();
    successSpy = vi.fn();

    await TestBed.configureTestingModule({
      imports: [
        PluginsPageComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl: { common: { errorServer: SERVER_ERROR } } },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        provideHttpClient(withInterceptors([errorHandlerInterceptor])),
        provideHttpClientTesting(),
        {
          provide: NotificationService,
          useValue: { success: successSpy, error: errorSpy, warning: warningSpy, info: vi.fn() },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(PluginsPageComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
    httpMock.expectOne('/api/supervisor/plugins').flush(items);
    httpMock.expectOne('/api/supervisor/plugins/catalog').flush([]);
    fixture.detectChanges();
  }

  afterEach(() => httpMock.verify());

  function toasts(): number {
    return errorSpy.mock.calls.length + warningSpy.mock.calls.length;
  }

  function toggleInput(): HTMLInputElement {
    return fixture.nativeElement.querySelector('.pp-toggle input') as HTMLInputElement;
  }

  function clickToggle(): void {
    toggleInput().click(); // native click flips DOM state and fires "change"
    fixture.detectChanges();
  }

  function flushToggle(
    action: 'enable' | 'disable',
    status: number,
    body: object | null = null,
  ): void {
    httpMock
      .expectOne(`/api/supervisor/plugins/installations/i1/${action}`)
      .flush(body, { status, statusText: 'x' });
    fixture.detectChanges();
  }

  it('enable: po błędzie 500 przełącznik wraca do OFF, dokładnie jeden toast (interceptor)', async () => {
    await setup([installation('i1', false)]);

    clickToggle();
    flushToggle('enable', 500);

    expect(toggleInput().checked).toBe(false);
    expect(component.installations()[0].enabled).toBe(false);
    expect(toasts()).toBe(1);
    expect(errorSpy).toHaveBeenCalledWith(SERVER_ERROR);
  });

  it('disable: po błędzie przełącznik wraca do ON, dokładnie jeden toast', async () => {
    await setup([installation('i1', true)]);

    clickToggle();
    flushToggle('disable', 500);

    expect(toggleInput().checked).toBe(true);
    expect(component.installations()[0].enabled).toBe(true);
    expect(toasts()).toBe(1);
  });

  it('enable: 422 z ProblemDetail - jeden toast z detail (z interceptora), przełącznik wraca', async () => {
    await setup([installation('i1', false)]);

    clickToggle();
    flushToggle('enable', 422, { detail: 'Plugin nie mógł zostać aktywowany.' });

    expect(toasts()).toBe(1);
    expect(warningSpy).toHaveBeenCalledWith('Plugin nie mógł zostać aktywowany.');
    expect(toggleInput().checked).toBe(false);
  });

  it('enable: 401 nie pokazuje żadnego toastu komponentu (obsługuje auth), przełącznik wraca', async () => {
    await setup([installation('i1', false)]);

    clickToggle();
    flushToggle('enable', 401);

    expect(toasts()).toBe(0);
    expect(toggleInput().checked).toBe(false);
  });

  it('enable: sukces przełącza stan na ON bez toastu błędu', async () => {
    await setup([installation('i1', false)]);

    clickToggle();
    flushToggle('enable', 200);

    expect(toggleInput().checked).toBe(true);
    expect(component.installations()[0].enabled).toBe(true);
    expect(toasts()).toBe(0);
    expect(successSpy).toHaveBeenCalledTimes(1);
  });

  it('rollback: błąd 429 pokazuje jeden toast z detail (z interceptora)', async () => {
    await setup([installation('i1', true, '2026-02-01T10:00:00Z'), installation('i0', false)]);

    component.rollback(component.installations()[0]);
    httpMock
      .expectOne('/api/supervisor/plugins/installations/i1/rollback/i0')
      .flush({ detail: 'Zbyt wiele operacji.' }, { status: 429, statusText: 'x' });

    expect(toasts()).toBe(1);
    expect(warningSpy).toHaveBeenCalledWith('Zbyt wiele operacji.');
  });

  it('permission toggle: stan DOM zawsze zgodny z sygnałem', async () => {
    await setup([]);
    HTMLDialogElement.prototype.showModal = vi.fn();
    HTMLDialogElement.prototype.close = vi.fn();
    component.openInstallDialog({ ...mockVersion, permissions: ['crm.read'] });
    fixture.detectChanges();
    const box = fixture.nativeElement.querySelector(
      '.pp-permissions-list input',
    ) as HTMLInputElement;

    box.click();
    fixture.detectChanges();
    expect(component.isPermissionGranted('crm.read')).toBe(true);
    expect(box.checked).toBe(true);

    box.click();
    fixture.detectChanges();
    expect(component.isPermissionGranted('crm.read')).toBe(false);
    expect(box.checked).toBe(false);
  });
});
