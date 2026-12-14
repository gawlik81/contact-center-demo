import { ComponentFixture, TestBed } from '@angular/core/testing';
import { signal, WritableSignal } from '@angular/core';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { of, throwError } from 'rxjs';
import { SocialIntegrationsComponent } from './social-integrations.component';
import { SocialIntegrationService } from '../../services/social-integration.service';
import { NotificationService } from '../../../../core/services/notification.service';
import { AuthService } from '../../../../core/services/auth.service';
import { SocialIntegration, SocialPlatform } from '../../models/social-integration.model';

function integration(
  platform: SocialPlatform,
  overrides: Partial<SocialIntegration> = {},
): SocialIntegration {
  return {
    integrationId: `int-${platform}`,
    platform,
    pageId: 'page-1',
    displayName: `${platform} page`,
    webhookStatus: 'ACTIVE',
    tokenExpiresAt: null,
    webhookUrl: '',
    createdAt: '2026-01-01T08:00:00Z',
    updatedAt: '2026-01-01T08:00:00Z',
    appSecretConfigured: false,
    verifyTokenConfigured: false,
    ...overrides,
  };
}

describe('SocialIntegrationsComponent - webhook secrets (FE-189)', () => {
  let fixture: ComponentFixture<SocialIntegrationsComponent>;
  let component: SocialIntegrationsComponent;
  let role: WritableSignal<string | null>;
  let list: SocialIntegration[];
  let updateSpy: ReturnType<typeof vi.fn>;
  let successSpy: ReturnType<typeof vi.fn>;
  let errorSpy: ReturnType<typeof vi.fn>;

  const dialogProto = HTMLDialogElement.prototype as unknown as Record<string, unknown>;
  const original = { showModal: dialogProto['showModal'], close: dialogProto['close'] };

  beforeEach(() => {
    dialogProto['showModal'] = function (this: HTMLDialogElement) {
      this.setAttribute('open', '');
    };
    dialogProto['close'] = function (this: HTMLDialogElement) {
      this.removeAttribute('open');
    };
  });

  const originalClipboard = Object.getOwnPropertyDescriptor(navigator, 'clipboard');

  afterEach(() => {
    if (originalClipboard) {
      Object.defineProperty(navigator, 'clipboard', originalClipboard);
    } else {
      delete (navigator as unknown as Record<string, unknown>)['clipboard'];
    }
    fixture?.destroy();
    dialogProto['showModal'] = original.showModal;
    dialogProto['close'] = original.close;
  });

  async function setup(items: SocialIntegration[], userRole: string | null = 'ADMIN') {
    list = items;
    role = signal(userRole);
    updateSpy = vi.fn();
    successSpy = vi.fn();
    errorSpy = vi.fn();

    await TestBed.configureTestingModule({
      imports: [
        SocialIntegrationsComponent,
        TranslocoTestingModule.forRoot({
          langs: {
            pl: {
              integrations: {
                social: {
                  secretConfigured: 'Skonfigurowany',
                  secretNotConfigured: 'Nie skonfigurowano',
                  noAppSecretWarning: 'Brak sekretu integracji',
                  webhookSecrets: 'Sekrety webhooka',
                  secretClear: 'Usuń zapisany sekret',
                  toggleSecretVisibility: 'Pokaż {{ field }}',
                  appSecretLabel: 'App Secret',
                  verifyTokenLabel: 'Verify token',
                  accessTokenLabel: 'Token dostępu',
                  secretWhitespaceOnly: 'Same spacje',
                  fieldTooLong: 'Maksymalnie {{ max }} znaków.',
                  webhookSecretsTitle: 'Sekrety — {{ platform }}',
                  webhookStatus: { ACTIVE: 'Aktywny' },
                },
              },
              common: { cancel: 'Anuluj', save: 'Zapisz', optional: 'opcjonalne' },
            },
          },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        {
          provide: SocialIntegrationService,
          useValue: {
            getIntegrations: () => of(list),
            updateWebhookSecrets: updateSpy,
            connectWhatsApp: vi.fn(),
            initiateOAuth: vi.fn(),
            deleteIntegration: vi.fn(),
          },
        },
        {
          provide: NotificationService,
          useValue: { success: successSpy, error: errorSpy, warning: vi.fn(), info: vi.fn() },
        },
        { provide: AuthService, useValue: { currentRole: role } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(SocialIntegrationsComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  }

  const text = () => (fixture.nativeElement as HTMLElement).textContent ?? '';
  const secretsDialog = () =>
    (fixture.nativeElement as HTMLElement).querySelector(
      'dialog[aria-labelledby="secrets-dialog-title"]',
    ) as HTMLDialogElement;

  describe('indicators and warning', () => {
    it('shows configured / not configured badges as text and warns when App Secret is missing', async () => {
      await setup([
        integration('FACEBOOK', { appSecretConfigured: false, verifyTokenConfigured: true }),
      ]);

      expect(text()).toContain('Skonfigurowany');
      expect(text()).toContain('Nie skonfigurowano');
      const warning = fixture.nativeElement.querySelector('.config-warning');
      expect(warning).toBeTruthy();
      expect(warning.textContent).toContain('Brak sekretu integracji');
    });

    it('does not warn when App Secret is configured', async () => {
      await setup([integration('INSTAGRAM', { appSecretConfigured: true })]);

      expect(fixture.nativeElement.querySelector('.config-warning')).toBeNull();
    });

    it('shows indicators for every connected platform', async () => {
      await setup([integration('FACEBOOK'), integration('INSTAGRAM'), integration('WHATSAPP')]);

      expect(fixture.nativeElement.querySelectorAll('.config-warning').length).toBe(3);
      expect(fixture.nativeElement.querySelectorAll('.secret-badge').length).toBe(6);
    });
  });

  describe('admin gating', () => {
    it('shows the "Sekrety webhooka" action to ADMIN', async () => {
      await setup([integration('FACEBOOK')]);
      expect(text()).toContain('Sekrety webhooka');
    });

    it('hides the action and refuses to open the dialog for non-admins', async () => {
      await setup([integration('FACEBOOK')], 'SUPERVISOR');

      expect(text()).not.toContain('Sekrety webhooka');
      component.openSecretsDialog(list[0]);
      expect(component.secretsIntegration()).toBeNull();
    });
  });

  describe('webhook URL', () => {
    it.each([
      ['FACEBOOK', '/api/webhooks/facebook'],
      ['INSTAGRAM', '/api/webhooks/instagram'],
      ['WHATSAPP', '/api/webhooks/whatsapp'],
    ] as [SocialPlatform, string][])(
      'builds the URL for %s without trailing slash',
      async (p, path) => {
        await setup([integration(p)]);

        expect(component.webhookUrl(p)).toBe(`${window.location.origin}${path}`);
        component.openSecretsDialog(list[0]);
        fixture.detectChanges();
        expect(
          (secretsDialog().querySelector('#secrets-webhook-url') as HTMLInputElement).value,
        ).toBe(`${window.location.origin}${path}`);
      },
    );

    it('prefers the DTO webhookUrl and falls back to the origin-based URL', async () => {
      await setup([
        integration('FACEBOOK', { webhookUrl: 'https://public.example/api/webhooks/facebook' }),
      ]);

      expect(component.webhookUrlFor(list[0])).toBe('https://public.example/api/webhooks/facebook');
      expect(component.webhookUrlFor({ ...list[0], webhookUrl: '  ' })).toBe(
        `${window.location.origin}/api/webhooks/facebook`,
      );
    });

    it('reports a copy failure when navigator.clipboard is unavailable', async () => {
      await setup([integration('FACEBOOK')]);
      Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true });

      component.copyWebhookUrl('https://x');

      expect(errorSpy).toHaveBeenCalled();
      expect(component.urlCopied()).toBe(false);
    });

    it('copies the URL to the clipboard', async () => {
      await setup([integration('FACEBOOK')]);
      const writeText = vi.fn().mockResolvedValue(undefined);
      Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });

      component.copyWebhookUrl('https://x/api/webhooks/facebook');
      await Promise.resolve();

      expect(writeText).toHaveBeenCalledWith('https://x/api/webhooks/facebook');
      expect(component.urlCopied()).toBe(true);
    });
  });

  describe('secrets dialog', () => {
    it('never prefills the inputs and renders them as password fields', async () => {
      await setup([integration('FACEBOOK', { appSecretConfigured: true })]);
      component.openSecretsDialog(list[0]);
      fixture.detectChanges();

      const inputs = secretsDialog().querySelectorAll<HTMLInputElement>(
        'input[autocomplete="new-password"]',
      );
      expect(inputs.length).toBe(2);
      inputs.forEach((i) => {
        expect(i.type).toBe('password');
        expect(i.value).toBe('');
      });
    });

    it('offers the clear control only for configured secrets', async () => {
      await setup([integration('FACEBOOK', { appSecretConfigured: true })]);
      component.openSecretsDialog(list[0]);
      fixture.detectChanges();

      expect(secretsDialog().querySelectorAll('.form-field__check').length).toBe(1);
    });

    it('sends null/null semantics: empty input is "unchanged" and submit is a no-op', async () => {
      await setup([integration('FACEBOOK')]);
      component.openSecretsDialog(list[0]);

      expect(component.secretsRequest()).toEqual({ appSecret: null, verifyToken: null });
      expect(component.secretsHasChanges()).toBe(false);
      component.onSecretsSubmit({ preventDefault: vi.fn() } as unknown as Event);
      expect(updateSpy).not.toHaveBeenCalled();
    });

    it('sends the new value for a typed field and null for the other (trimmed)', async () => {
      const updated = integration('FACEBOOK', { appSecretConfigured: true });
      await setup([integration('FACEBOOK')]);
      updateSpy.mockReturnValue(of(updated));
      component.openSecretsDialog(list[0]);
      component.appSecretInput.set('  s3cret  ');

      component.onSecretsSubmit({ preventDefault: vi.fn() } as unknown as Event);

      expect(updateSpy).toHaveBeenCalledWith('int-FACEBOOK', {
        appSecret: 's3cret',
        verifyToken: null,
      });
      expect(successSpy).toHaveBeenCalled();
      expect(component.integrations()[0].appSecretConfigured).toBe(true);
      expect(component.appSecretInput()).toBe('');
    });

    it('sends "" for an explicitly cleared field, overriding typed text', async () => {
      await setup([integration('FACEBOOK', { verifyTokenConfigured: true })]);
      updateSpy.mockReturnValue(of(list[0]));
      component.openSecretsDialog(list[0]);
      component.verifyTokenInput.set('typed');
      component.setClearVerifyToken(true);

      expect(component.verifyTokenInput()).toBe('');
      component.onSecretsSubmit({ preventDefault: vi.fn() } as unknown as Event);

      expect(updateSpy).toHaveBeenCalledWith('int-FACEBOOK', {
        appSecret: null,
        verifyToken: '',
      });
    });

    it('shows an error toast and keeps the dialog data on failure', async () => {
      await setup([integration('FACEBOOK')]);
      updateSpy.mockReturnValue(throwError(() => new Error('403')));
      component.openSecretsDialog(list[0]);
      component.appSecretInput.set('x');

      component.onSecretsSubmit({ preventDefault: vi.fn() } as unknown as Event);

      expect(errorSpy).toHaveBeenCalled();
      expect(component.savingSecrets()).toBe(false);
      expect(component.appSecretInput()).toBe('x');
    });
  });

  describe('dialog a11y and ordering', () => {
    it('renders title and first input BEFORE showModal and focuses the first input', async () => {
      await setup([integration('FACEBOOK')]);
      const seen = { title: '', input: false };
      vi.spyOn(secretsDialog(), 'showModal').mockImplementation(function (this: HTMLDialogElement) {
        seen.title = this.querySelector('#secrets-dialog-title')?.textContent ?? '';
        seen.input = !!this.querySelector('#secrets-app-secret');
        this.setAttribute('open', '');
      });

      component.openSecretsDialog(list[0]);

      expect(seen.title).toContain('Facebook');
      expect(seen.input).toBe(true);
      expect(document.activeElement?.id).toBe('secrets-app-secret');
    });

    it('title element exists even when no integration is selected', async () => {
      await setup([integration('FACEBOOK')]);
      expect(secretsDialog().querySelector('#secrets-dialog-title')).toBeTruthy();
    });

    it('resets the selected integration and wipes inputs when the dialog closes', async () => {
      await setup([integration('FACEBOOK')]);
      component.openSecretsDialog(list[0]);
      component.appSecretInput.set('x');
      component.verifyTokenInput.set('y');

      component.onSecretsDialogClosed();

      expect(component.secretsIntegration()).toBeNull();
      expect(component.appSecretInput()).toBe('');
      expect(component.verifyTokenInput()).toBe('');
    });

    it('returns focus to the triggering button on close', async () => {
      await setup([integration('FACEBOOK')]);
      const trigger = document.createElement('button');
      document.body.appendChild(trigger);
      trigger.focus();
      component.openSecretsDialog(list[0]);

      component.onSecretsDialogClosed();

      expect(document.activeElement).toBe(trigger);
      trigger.remove();
    });

    it('uses a constant aria-label naming the field plus aria-pressed on the toggles', async () => {
      await setup([integration('FACEBOOK')]);
      component.openSecretsDialog(list[0]);
      fixture.detectChanges();

      const btn = secretsDialog().querySelector('.form-field__input-action') as HTMLButtonElement;
      expect(btn.getAttribute('aria-label')).toBe('Pokaż App Secret');
      expect(btn.getAttribute('aria-pressed')).toBe('false');
      component.appSecretVisible.set(true);
      fixture.detectChanges();
      expect(btn.getAttribute('aria-label')).toBe('Pokaż App Secret');
      expect(btn.getAttribute('aria-pressed')).toBe('true');
    });

    it('renders the webhook URL as a labelled read-only input', async () => {
      await setup([integration('FACEBOOK')]);
      component.openSecretsDialog(list[0]);
      fixture.detectChanges();

      const input = secretsDialog().querySelector('#secrets-webhook-url') as HTMLInputElement;
      expect(input.readOnly).toBe(true);
      expect(secretsDialog().querySelector('label[for="secrets-webhook-url"]')).toBeTruthy();
    });
  });

  describe('input edge cases', () => {
    it('whitespace-only input counts as unchanged, shows a hint and keeps Save disabled', async () => {
      await setup([integration('FACEBOOK')]);
      component.openSecretsDialog(list[0]);
      component.appSecretInput.set('   ');
      fixture.detectChanges();

      expect(component.secretsRequest()).toEqual({ appSecret: null, verifyToken: null });
      expect(secretsDialog().textContent).toContain('Same spacje');
      const save = secretsDialog().querySelector('button[type="submit"]') as HTMLButtonElement;
      expect(save.disabled).toBe(true);
    });

    it('does not truncate over-long input; shows an error and blocks submit', async () => {
      await setup([integration('FACEBOOK')]);
      component.openSecretsDialog(list[0]);
      component.appSecretInput.set('a'.repeat(component.maxSecretLength + 1));
      fixture.detectChanges();

      expect(secretsDialog().querySelector('#secrets-app-secret')?.hasAttribute('maxlength')).toBe(
        false,
      );
      expect(secretsDialog().textContent).toContain('Maksymalnie 512 znaków.');
      component.onSecretsSubmit({ preventDefault: vi.fn() } as unknown as Event);
      expect(updateSpy).not.toHaveBeenCalled();
    });

    it('clears both fields at once with "" / ""', async () => {
      await setup([
        integration('FACEBOOK', { appSecretConfigured: true, verifyTokenConfigured: true }),
      ]);
      updateSpy.mockReturnValue(of(list[0]));
      component.openSecretsDialog(list[0]);
      component.setClearAppSecret(true);
      component.setClearVerifyToken(true);

      component.onSecretsSubmit({ preventDefault: vi.fn() } as unknown as Event);

      expect(updateSpy).toHaveBeenCalledWith('int-FACEBOOK', { appSecret: '', verifyToken: '' });
    });
  });

  describe('WhatsApp connect with optional secrets', () => {
    it('includes appSecret / verifyToken only when filled', async () => {
      await setup([]);
      const connect = vi.fn().mockReturnValue(of(integration('WHATSAPP')));
      (
        TestBed.inject(SocialIntegrationService) as unknown as { connectWhatsApp: unknown }
      ).connectWhatsApp = connect;
      component.openWhatsappConnectDialog();
      component.whatsappPhoneNumberId.set('1');
      component.whatsappAccessToken.set('t');
      component.whatsappDisplayName.set('n');

      component.onWhatsappFormSubmit({ preventDefault: vi.fn() } as unknown as Event);
      expect(connect.mock.calls[0][0].appSecret).toBeUndefined();
      expect(connect.mock.calls[0][0].verifyToken).toBeUndefined();

      component.openWhatsappConnectDialog();
      component.whatsappPhoneNumberId.set('1');
      component.whatsappAccessToken.set('t');
      component.whatsappDisplayName.set('n');
      component.whatsappAppSecret.set(' sec ');
      component.whatsappVerifyToken.set(' vt ');
      component.onWhatsappFormSubmit({ preventDefault: vi.fn() } as unknown as Event);
      expect(connect.mock.calls[1][0]).toMatchObject({ appSecret: 'sec', verifyToken: 'vt' });
    });

    it('renders the connect secret inputs as empty password fields', async () => {
      await setup([]);
      component.openWhatsappConnectDialog();
      fixture.detectChanges();

      const el = fixture.nativeElement.querySelector('#whatsapp-app-secret') as HTMLInputElement;
      expect(el.type).toBe('password');
      expect(el.autocomplete).toBe('new-password');
      expect(el.value).toBe('');
    });
  });
});
