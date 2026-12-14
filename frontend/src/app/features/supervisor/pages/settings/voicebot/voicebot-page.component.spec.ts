import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { Observable, Subject, of, throwError } from 'rxjs';
import pl from '../../../../../../../public/i18n/pl.json';
import { NotificationService } from '../../../../../core/services/notification.service';
import {
  VoicebotConfig,
  VoicebotConfigService,
  VoicebotTestResult,
  VoicebotUsage,
} from '../../../services/voicebot-config.service';
import { VoicebotPageComponent } from './voicebot-page.component';

// jsdom does not implement HTMLDialogElement.showModal/close.
beforeAll(() => {
  HTMLDialogElement.prototype.showModal = function (this: HTMLDialogElement) {
    this.setAttribute('open', '');
  };
  HTMLDialogElement.prototype.close = function (this: HTMLDialogElement) {
    this.removeAttribute('open');
  };
});

const SECRET = 'a'.repeat(64);

function config(over: Partial<VoicebotConfig> = {}): VoicebotConfig {
  return {
    configured: true,
    aiAgentsAllowed: true,
    enabled: false,
    region: 'US',
    agentId: 'agent_123',
    apiKeyMasked: '●●●●●●●●...a1b2',
    apiKeyConfigured: true,
    toolSecretConfigured: true,
    toolSecretRotatedAt: '2026-12-01T10:00:00Z',
    webhookSecretConfigured: false,
    maxConcurrentCalls: 3,
    unlimited: false,
    effectiveMaxConcurrentCalls: 3,
    version: 0,
    updatedAt: '2026-12-01T10:00:00Z',
    updatedBy: null,
    status: 'DISABLED',
    warnings: ['WEBHOOK_SECRET_MISSING'],
    toolEscalateUrl: 'https://cc.example/api/voicebot/tools/escalate/t1',
    toolSaveDataUrl: 'https://cc.example/api/voicebot/tools/save-data/t1',
    postCallUrl: 'https://cc.example/api/voicebot/post-call/t1',
    toolSecretHeaderName: 'X-CC-Tool-Secret',
    sessionTokenVariable: 'cc_session_token',
    previousToolSecretValidUntil: null,
    ...over,
  };
}

function empty(): VoicebotConfig {
  return config({
    configured: false,
    enabled: false,
    agentId: null,
    apiKeyMasked: null,
    apiKeyConfigured: false,
    toolSecretConfigured: false,
    toolSecretRotatedAt: null,
    maxConcurrentCalls: null,
    unlimited: false,
    effectiveMaxConcurrentCalls: null,
    version: null,
    status: 'NOT_CONFIGURED',
    warnings: [],
  });
}

function usage(): VoicebotUsage {
  return {
    available: true,
    platformEnabled: true,
    configured: true,
    enabled: true,
    activeCalls: 1,
    maxConcurrentCalls: 3,
    effectiveMaxConcurrentCalls: 3,
    globalCeilingReached: false,
    skippedToday: 0,
    skippedLast7Days: 0,
  };
}

function testResult(over: Partial<VoicebotTestResult> = {}): VoicebotTestResult {
  return { success: true, errorCode: null, warnings: [], missing: [], hint: null, ...over };
}

const httpError = (status: number, error?: unknown) => new HttpErrorResponse({ status, error });

describe('VoicebotPageComponent', () => {
  let fixture: ComponentFixture<VoicebotPageComponent>;
  let component: VoicebotPageComponent;
  let svc: {
    getConfig: ReturnType<typeof vi.fn>;
    saveConfig: ReturnType<typeof vi.fn>;
    deleteConfig: ReturnType<typeof vi.fn>;
    rotateToolSecret: ReturnType<typeof vi.fn>;
    endPreviousToolSecret: ReturnType<typeof vi.fn>;
    setWebhookSecret: ReturnType<typeof vi.fn>;
    clearWebhookSecret: ReturnType<typeof vi.fn>;
    getUsage: ReturnType<typeof vi.fn>;
    testConnection: ReturnType<typeof vi.fn>;
  };

  const el = () => fixture.nativeElement as HTMLElement;
  const q = <T extends HTMLElement>(sel: string) => el().querySelector(sel) as T | null;
  const click = (sel: string) => {
    q<HTMLElement>(sel)!.click();
    fixture.detectChanges();
  };
  const type = (sel: string, value: string) => {
    const input = q<HTMLInputElement>(sel)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  };

  async function setup(initial: VoicebotConfig | Observable<VoicebotConfig>) {
    svc = {
      getConfig: vi.fn().mockReturnValue(initial instanceof Observable ? initial : of(initial)),
      saveConfig: vi.fn().mockReturnValue(of(config())),
      deleteConfig: vi.fn().mockReturnValue(of(undefined)),
      rotateToolSecret: vi.fn(),
      endPreviousToolSecret: vi.fn(),
      setWebhookSecret: vi.fn(),
      clearWebhookSecret: vi.fn(),
      getUsage: vi.fn().mockReturnValue(of(usage())),
      testConnection: vi.fn().mockReturnValue(of(testResult())),
    };
    await TestBed.configureTestingModule({
      imports: [
        VoicebotPageComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        { provide: VoicebotConfigService, useValue: svc },
        {
          provide: NotificationService,
          useValue: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
        },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(VoicebotPageComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  }

  afterEach(() => {
    vi.useRealTimers();
    localStorage.clear();
  });

  describe('states', () => {
    it('shows a loading skeleton until the config arrives', async () => {
      const pending = new Subject<VoicebotConfig>();
      await setup(pending);
      expect(q('.skeleton-wrapper')).not.toBeNull();
      pending.next(config());
      pending.complete();
      fixture.detectChanges();
      expect(q('.skeleton-wrapper')).toBeNull();
      expect(q('form')).not.toBeNull();
    });

    it('shows a load error with retry', async () => {
      await setup(throwError(() => httpError(500)));
      expect(q('[data-testid="vb-load-error"]')).not.toBeNull();
      svc.getConfig.mockReturnValue(of(config()));
      click('[data-testid="vb-load-error"] button');
      expect(q('[data-testid="vb-load-error"]')).toBeNull();
      expect(q('form')).not.toBeNull();
    });

    it('names the allowed range in the limit label', async () => {
      await setup(config());
      expect(q('label[for="vb-limit-value"]')!.textContent).toContain('0-1000');
    });

    it('shows the empty state and a form with a default limit of 1', async () => {
      await setup(empty());
      expect(q('[data-testid="vb-empty"]')).not.toBeNull();
      expect(q<HTMLInputElement>('#vb-limit-value')!.value).toBe('1');
      expect(q('[data-testid="vb-delete"]')).toBeNull();
      expect(q('[data-testid="vb-status"]')!.textContent).toContain('Nieskonfigurowany');
    });

    it('renders warnings from codes, with a generic text for unknown codes', async () => {
      await setup(config({ warnings: ['WEBHOOK_SECRET_MISSING', 'SOMETHING_NEW'] }));
      const text = q('[data-testid="vb-warnings"]')!.textContent!;
      expect(text).toContain('transkrypty rozmów będą odrzucane');
      expect(text).toContain('SOMETHING_NEW');
    });
  });

  describe('secrets are write-only', () => {
    it('never prefills the API key and shows the mask and "set" states', async () => {
      await setup(config());
      expect(q<HTMLInputElement>('#vb-api-key')!.value).toBe('');
      expect(q('[data-testid="vb-api-key-state"]')!.textContent).toContain('●●●●●●●●...a1b2');
      expect(q('[data-testid="vb-api-key-state"]')!.textContent).toContain('Ustawiony');
      expect(q('[data-testid="vb-webhook-state"]')!.textContent).toContain('Nie ustawiony');
      expect(q<HTMLInputElement>('#vb-api-key')!.autocomplete).toBe('new-password');
    });

    it('sends no apiKey when the field is left empty', async () => {
      await setup(config());
      component.form.markAsDirty();
      component.onSubmit();
      expect(svc.saveConfig.mock.calls[0][0].apiKey).toBeNull();
    });
  });

  describe('limit', () => {
    it('sends a positive number with unlimited=false and the loaded version', async () => {
      await setup(config({ version: 7 }));
      type('#vb-limit-value', '5');
      component.onSubmit();
      expect(svc.saveConfig).toHaveBeenCalledWith(
        expect.objectContaining({ maxConcurrentCalls: 5, unlimited: false, version: 7 }),
      );
    });

    it('sends 0 as 0 (bot paused), not null, and explains it', async () => {
      await setup(config());
      type('#vb-limit-value', '0');
      expect(q('[data-testid="vb-limit-paused"]')).not.toBeNull();
      component.onSubmit();
      const body = svc.saveConfig.mock.calls[0][0];
      expect(body.maxConcurrentCalls).toBe(0);
      expect(body.unlimited).toBe(false);
      expect(body.version).toBe(0); // version 0 is a real version
    });

    it('sends unlimited=true with a null number for "bez limitu" and disables the field', async () => {
      await setup(config());
      const unlimited = q<HTMLInputElement>('input[type="radio"][value="unlimited"]')!;
      unlimited.click();
      fixture.detectChanges();
      expect(q<HTMLInputElement>('#vb-limit-value')!.disabled).toBe(true);
      component.onSubmit();
      expect(svc.saveConfig).toHaveBeenCalledWith(
        expect.objectContaining({ maxConcurrentCalls: null, unlimited: true }),
      );
    });

    it('creates with version null in the empty state', async () => {
      await setup(empty());
      component.onSubmit();
      expect(svc.saveConfig).toHaveBeenCalledWith(
        expect.objectContaining({ version: null, maxConcurrentCalls: 1, unlimited: false }),
      );
    });

    it.each(['-1', '1001', '2.5'])(
      'rejects %s in the form and does not call the API',
      async (v) => {
        await setup(config());
        type('#vb-limit-value', v);
        component.onSubmit();
        fixture.detectChanges();
        expect(svc.saveConfig).not.toHaveBeenCalled();
        expect(q('#vb-limit-error')).not.toBeNull();
        expect(q('#vb-limit-value')!.getAttribute('aria-invalid')).toBe('true');
        expect(q('#vb-limit-value')!.getAttribute('aria-describedby')).toContain('vb-limit-error');
      },
    );

    it('rejects an empty limit', async () => {
      await setup(config());
      type('#vb-limit-value', '');
      component.onSubmit();
      expect(svc.saveConfig).not.toHaveBeenCalled();
    });

    it('shows the platform ceiling when it is lower than the tenant limit', async () => {
      await setup(config({ maxConcurrentCalls: 10, effectiveMaxConcurrentCalls: 4 }));
      expect(q('[data-testid="vb-effective"]')!.textContent).toContain('4');
    });
  });

  describe('save and errors', () => {
    it('blocks a double submit', async () => {
      const pending = new Subject<VoicebotConfig>();
      await setup(config());
      svc.saveConfig.mockReturnValue(pending);
      component.form.markAsDirty();
      component.onSubmit();
      component.onSubmit();
      expect(svc.saveConfig).toHaveBeenCalledTimes(1);
      expect(component.isSaveDisabled()).toBe(true);
    });

    it('409 VERSION_CONFLICT asks for a reload and does not retry or overwrite', async () => {
      await setup(config());
      svc.saveConfig.mockReturnValue(
        throwError(() => httpError(409, { code: 'VERSION_CONFLICT' })),
      );
      component.form.markAsDirty();
      component.onSubmit();
      fixture.detectChanges();
      expect(q('[data-testid="vb-banner"]')!.textContent).toContain('zmieniona przez inną osobę');
      expect(svc.saveConfig).toHaveBeenCalledTimes(1);
      svc.getConfig.mockClear();
      click('[data-testid="vb-banner"] button');
      expect(svc.getConfig).toHaveBeenCalledTimes(1);
      expect(q('[data-testid="vb-banner"]')).toBeNull();
    });

    it('409 CONFIGURATION_INCOMPLETE and AI_AGENTS_NOT_ALLOWED have their own messages', async () => {
      await setup(config());
      svc.saveConfig.mockReturnValue(
        throwError(() => httpError(409, { code: 'CONFIGURATION_INCOMPLETE' })),
      );
      component.form.markAsDirty();
      component.onSubmit();
      fixture.detectChanges();
      expect(q('[data-testid="vb-banner"]')!.textContent).toContain('wygeneruj sekret narzędzia');

      svc.saveConfig.mockReturnValue(
        throwError(() => httpError(409, { code: 'AI_AGENTS_NOT_ALLOWED' })),
      );
      component.onSubmit();
      fixture.detectChanges();
      expect(q('[data-testid="vb-banner"]')!.textContent).toContain('nie są włączeni');
    });

    it('400 marks the offending field and clears the error when the user edits it', async () => {
      await setup(config());
      svc.saveConfig.mockReturnValue(
        throwError(() => httpError(400, { errors: { agentId: 'zle' } })),
      );
      component.form.markAsDirty();
      component.onSubmit();
      fixture.detectChanges();
      expect(q('#vb-agent-id')!.getAttribute('aria-invalid')).toBe('true');
      expect(q('#vb-agent-id-error')).not.toBeNull();
      type('#vb-agent-id', 'agent_456');
      expect(q('#vb-agent-id-error')).toBeNull();
    });

    it.each([
      [403, 'Nie masz uprawnień'],
      [0, 'Brak połączenia'],
      [500, 'Nie udało się wykonać operacji'],
    ])('status %i has a distinct message', async (status, text) => {
      await setup(config());
      svc.saveConfig.mockReturnValue(throwError(() => httpError(status)));
      component.form.markAsDirty();
      component.onSubmit();
      fixture.detectChanges();
      expect(q('[data-testid="vb-banner"]')!.textContent).toContain(text);
    });

    it('applies the saved config and resets the form (apiKey cleared)', async () => {
      await setup(config());
      type('#vb-api-key', 'sk_new_key');
      svc.saveConfig.mockReturnValue(of(config({ version: 1, status: 'ACTIVE' })));
      component.onSubmit();
      fixture.detectChanges();
      expect(svc.saveConfig.mock.calls[0][0].apiKey).toBe('sk_new_key');
      expect(q<HTMLInputElement>('#vb-api-key')!.value).toBe('');
      expect(q('[data-testid="vb-status"]')!.textContent).toContain('Aktywny');
    });
  });

  describe('region and URLs', () => {
    it('keeps an unknown region visible and unchanged on save', async () => {
      await setup(config({ region: 'AP' }));
      expect(q<HTMLSelectElement>('#vb-region')!.value).toBe('AP');
      expect(q('[data-testid="vb-region-unknown"]')).not.toBeNull();
      component.form.markAsDirty();
      component.onSubmit();
      expect(svc.saveConfig.mock.calls[0][0].region).toBe('AP');
    });

    it('explains a single missing URL on its own row', async () => {
      await setup(config({ postCallUrl: null }));
      expect(q('[data-testid="vb-post-call-url-missing"]')).not.toBeNull();
      expect(q('[data-testid="vb-tool-url-missing"]')).toBeNull();
      expect(q('[data-testid="vb-tool-url"]')).not.toBeNull();
    });
  });

  describe('permission not granted', () => {
    beforeEach(async () => {
      await setup(config({ aiAgentsAllowed: false, status: 'NOT_ALLOWED' }));
    });

    it('explains and disables the form, with no save', () => {
      expect(q('[data-testid="vb-not-allowed"]')!.textContent).toContain(
        'Agenci AI nie są włączeni dla Twojej organizacji',
      );
      const controls = el().querySelectorAll<HTMLInputElement>('form input, form select');
      expect(controls.length).toBeGreaterThan(0);
      controls.forEach((c) => expect(c.disabled).toBe(true));
      expect(q<HTMLButtonElement>('[data-testid="vb-save"]')!.disabled).toBe(true);
      component.onSubmit();
      expect(svc.saveConfig).not.toHaveBeenCalled();
    });

    it('hides the secrets section (backend does not check the permission there)', () => {
      expect(q('#vb-secrets-title')).toBeNull();
      expect(q('[data-testid="vb-rotate"]')).toBeNull();
    });
  });

  describe('tool secret rotation', () => {
    const rotation = {
      toolSecret: SECRET,
      toolSecretHeaderName: 'X-CC-Tool-Secret',
      toolSecretRotatedAt: '2026-12-10T10:00:00.123456789Z',
      previousToolSecretValidUntil: '2026-12-11T10:00:00Z',
      version: 4,
    };

    it('first generation needs no confirmation and shows the secret once in a dialog', async () => {
      await setup(config({ toolSecretConfigured: false, toolSecretRotatedAt: null }));
      svc.rotateToolSecret.mockReturnValue(of({ ...rotation, previousToolSecretValidUntil: null }));
      svc.getConfig.mockReturnValue(of(config()));
      click('[data-testid="vb-rotate"]');
      expect(svc.rotateToolSecret).toHaveBeenCalledWith(0);
      const dialog = q<HTMLDialogElement>('app-voicebot-tool-secret-dialog dialog')!;
      expect(dialog.hasAttribute('open')).toBe(true);
      expect(q<HTMLInputElement>('#secret-dialog-value')!.value).toBe(SECRET);
      expect(dialog.textContent).toContain('nie będzie można go odczytać ani odzyskać');
      expect(dialog.getAttribute('aria-labelledby')).toBe('secret-dialog-title');
    });

    it('the rotation confirmation does not hardcode the window length', async () => {
      await setup(config());
      click('[data-testid="vb-rotate"]');
      expect(q('app-confirm-dialog')!.textContent).not.toContain('24');
    });

    it('rotating an existing secret asks for confirmation first', async () => {
      await setup(config());
      click('[data-testid="vb-rotate"]');
      expect(svc.rotateToolSecret).not.toHaveBeenCalled();
      expect(q('app-confirm-dialog')).not.toBeNull();
      svc.rotateToolSecret.mockReturnValue(of(rotation));
      svc.getConfig.mockReturnValue(of(config({ version: 4 })));
      (q('app-confirm-dialog .btn-primary') as HTMLElement).click();
      fixture.detectChanges();
      expect(svc.rotateToolSecret).toHaveBeenCalledWith(0);
      expect(q('#secret-dialog-value')).not.toBeNull();
    });

    it('warns that rotating now invalidates the secret in the previous slot', async () => {
      await setup(config({ previousToolSecretValidUntil: '2026-12-11T10:00:00Z' }));
      click('[data-testid="vb-rotate"]');
      expect(q('app-confirm-dialog')!.textContent).toContain('w ciągu kilku minut');
    });

    it('closing the dialog removes the secret from the DOM, component state and storage', async () => {
      await setup(config({ toolSecretConfigured: false }));
      svc.rotateToolSecret.mockReturnValue(of(rotation));
      svc.getConfig.mockReturnValue(of(config()));
      click('[data-testid="vb-rotate"]');
      expect(q<HTMLInputElement>('#secret-dialog-value')!.value).toBe(SECRET); // visible while open
      const stored = JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage });
      expect(stored).not.toContain(SECRET);

      click('app-voicebot-tool-secret-dialog .btn-primary');
      expect(q('app-voicebot-tool-secret-dialog')).toBeNull();
      expect(component.revealed()).toBeNull();
      expect(JSON.stringify(component.config())).not.toContain(SECRET);
      expect(q('#secret-dialog-value')).toBeNull();
      expect(el().textContent).not.toContain(SECRET);
    });

    it('the dialog ignores Escape so the secret is not lost by accident', async () => {
      await setup(config({ toolSecretConfigured: false }));
      svc.rotateToolSecret.mockReturnValue(of(rotation));
      svc.getConfig.mockReturnValue(of(config()));
      click('[data-testid="vb-rotate"]');
      const dialog = q<HTMLDialogElement>('app-voicebot-tool-secret-dialog dialog')!;
      const ev = new Event('cancel', { cancelable: true });
      dialog.dispatchEvent(ev);
      expect(ev.defaultPrevented).toBe(true);
      expect(q('#secret-dialog-value')).not.toBeNull();
    });

    it('a native close of the dialog (not our button) also drops the secret', async () => {
      await setup(config({ toolSecretConfigured: false }));
      svc.rotateToolSecret.mockReturnValue(of(rotation));
      svc.getConfig.mockReturnValue(of(config()));
      click('[data-testid="vb-rotate"]');
      const dialog = q<HTMLDialogElement>('app-voicebot-tool-secret-dialog dialog')!;
      dialog.close();
      dialog.dispatchEvent(new Event('close')); // jsdom's close() fires no event; browsers do
      fixture.detectChanges();
      expect(component.revealed()).toBeNull();
      expect(q('app-voicebot-tool-secret-dialog')).toBeNull();
      expect(el().textContent).not.toContain(SECRET);
    });

    it('the dialog warning mentions the clipboard and Esc', async () => {
      await setup(config({ toolSecretConfigured: false }));
      svc.rotateToolSecret.mockReturnValue(of(rotation));
      svc.getConfig.mockReturnValue(of(config()));
      click('[data-testid="vb-rotate"]');
      const text = q('app-voicebot-tool-secret-dialog dialog')!.textContent!;
      expect(text).toContain('schowku');
      expect(text).toContain('Esc');
    });

    it('after the first rotation in the empty state the form shows what the server created', async () => {
      await setup(empty());
      svc.rotateToolSecret.mockReturnValue(
        of({ ...rotation, version: 0, previousToolSecretValidUntil: null }),
      );
      svc.getConfig.mockReturnValue(
        of(
          config({
            version: 0,
            maxConcurrentCalls: null,
            unlimited: true,
            toolSecretConfigured: true,
          }),
        ),
      );
      click('[data-testid="vb-rotate"]');
      fixture.detectChanges();
      expect(component.form.controls.limitMode.value).toBe('unlimited');
      expect(q<HTMLInputElement>('#vb-limit-value')!.disabled).toBe(true);
    });

    it('does not reset a form the user has already edited after the first rotation', async () => {
      await setup(empty());
      type('#vb-agent-id', 'agent_typed');
      svc.rotateToolSecret.mockReturnValue(
        of({ ...rotation, version: 0, previousToolSecretValidUntil: null }),
      );
      svc.getConfig.mockReturnValue(of(config({ unlimited: true, maxConcurrentCalls: null })));
      click('[data-testid="vb-rotate"]');
      expect(q<HTMLInputElement>('#vb-agent-id')!.value).toBe('agent_typed');
    });

    it('copy button copies the secret and announces it', async () => {
      await setup(config({ toolSecretConfigured: false }));
      svc.rotateToolSecret.mockReturnValue(of(rotation));
      svc.getConfig.mockReturnValue(of(config()));
      const writeText = vi.fn().mockResolvedValue(undefined);
      Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
      click('[data-testid="vb-rotate"]');
      click('app-voicebot-tool-secret-dialog .btn-outline');
      await fixture.whenStable();
      await Promise.resolve();
      fixture.detectChanges();
      expect(writeText).toHaveBeenCalledWith(SECRET);
      const live = q('app-voicebot-tool-secret-dialog [role="status"]')!;
      expect(live.getAttribute('aria-live')).toBe('polite');
    });

    it('429 shows the wait time, blocks the button and does not retry', async () => {
      await setup(config({ toolSecretConfigured: false }));
      svc.rotateToolSecret.mockReturnValue(
        throwError(() =>
          httpError(429, { code: 'TOOL_SECRET_ROTATION_RATE_LIMITED', retryAfterSeconds: 1800 }),
        ),
      );
      click('[data-testid="vb-rotate"]');
      expect(q('[data-testid="vb-banner"]')!.textContent).toContain('30 min');
      expect(q<HTMLButtonElement>('[data-testid="vb-rotate"]')!.disabled).toBe(true);
      expect(svc.rotateToolSecret).toHaveBeenCalledTimes(1);
    });

    it('409 on rotation shows the reload prompt and does not retry', async () => {
      await setup(config({ toolSecretConfigured: false }));
      svc.rotateToolSecret.mockReturnValue(
        throwError(() => httpError(409, { code: 'VERSION_CONFLICT' })),
      );
      click('[data-testid="vb-rotate"]');
      expect(q('[data-testid="vb-banner"] button')).not.toBeNull();
      expect(svc.rotateToolSecret).toHaveBeenCalledTimes(1);
    });
  });

  describe('previous secret window', () => {
    it('shows the window end and ends it after confirmation using the latest version', async () => {
      await setup(config({ version: 9, previousToolSecretValidUntil: '2026-12-11T10:00:00Z' }));
      expect(q('[data-testid="vb-previous-window"]')).not.toBeNull();
      svc.endPreviousToolSecret.mockReturnValue(
        of(config({ version: 10, previousToolSecretValidUntil: null })),
      );
      click('[data-testid="vb-end-previous"]');
      expect(svc.endPreviousToolSecret).not.toHaveBeenCalled();
      (q('app-confirm-dialog .btn-danger') as HTMLElement).click();
      fixture.detectChanges();
      expect(svc.endPreviousToolSecret).toHaveBeenCalledWith(9);
      expect(q('[data-testid="vb-previous-window"]')).toBeNull();
    });
  });

  describe('webhook secret', () => {
    it('clears the typed secret on reload after a 409', async () => {
      await setup(config());
      type('#vb-webhook-secret', 'whsec_typed');
      svc.setWebhookSecret.mockReturnValue(
        throwError(() => httpError(409, { code: 'VERSION_CONFLICT' })),
      );
      click('[data-testid="vb-webhook-save"]');
      expect(q<HTMLInputElement>('#vb-webhook-secret')!.value).toBe('');
      expect(component.webhookSecret.value).toBe('');
    });

    it('clears the typed secret when the config is reloaded', async () => {
      await setup(config());
      type('#vb-webhook-secret', 'whsec_typed');
      component.reload();
      fixture.detectChanges();
      expect(component.webhookSecret.value).toBe('');
    });

    it('sends the trimmed secret with the version and clears the field afterwards', async () => {
      await setup(config({ version: 2 }));
      svc.setWebhookSecret.mockReturnValue(
        of(config({ version: 3, webhookSecretConfigured: true })),
      );
      type('#vb-webhook-secret', '  whsec_abc  ');
      click('[data-testid="vb-webhook-save"]');
      expect(svc.setWebhookSecret).toHaveBeenCalledWith('whsec_abc', 2);
      expect(q<HTMLInputElement>('#vb-webhook-secret')!.value).toBe('');
      expect(q('[data-testid="vb-webhook-state"]')!.textContent).toContain('Ustawiony');
    });

    it('rejects an empty secret without calling the API', async () => {
      await setup(config());
      click('[data-testid="vb-webhook-save"]');
      expect(svc.setWebhookSecret).not.toHaveBeenCalled();
      expect(q('#vb-webhook-error')).not.toBeNull();
      expect(q('#vb-webhook-secret')!.getAttribute('aria-invalid')).toBe('true');
    });

    it('clearing needs confirmation', async () => {
      await setup(config({ webhookSecretConfigured: true, warnings: [] }));
      svc.clearWebhookSecret.mockReturnValue(of(config({ version: 1 })));
      click('[data-testid="vb-webhook-clear"]');
      expect(svc.clearWebhookSecret).not.toHaveBeenCalled();
      (q('app-confirm-dialog .btn-danger') as HTMLElement).click();
      expect(svc.clearWebhookSecret).toHaveBeenCalledWith(0);
    });
  });

  describe('values to paste into ElevenLabs', () => {
    it('shows URLs, header name and variable with copy buttons', async () => {
      await setup(config());
      expect(q('[data-testid="vb-tool-url"]')!.textContent).toContain('/escalate/t1');
      expect(q('[data-testid="vb-post-call-url"]')!.textContent).toContain('/post-call/t1');
      expect(q('[data-testid="vb-header-name"]')!.textContent).toBe('X-CC-Tool-Secret');
      expect(q('[data-testid="vb-session-var"]')!.textContent).toBe('cc_session_token');
      expect(el().querySelectorAll('[data-testid="vb-paste"] button').length).toBe(5);
      expect(q('[data-testid="vb-save-data-url"]')!.textContent).toContain('save-data');
      expect(q('[data-testid="vb-urls-missing"]')).toBeNull();
    });

    it('omits null URLs and explains why', async () => {
      await setup(
        config({
          toolEscalateUrl: null,
          toolSaveDataUrl: null,
          postCallUrl: null,
          warnings: ['BASE_URL_NOT_CONFIGURED'],
        }),
      );
      expect(q('[data-testid="vb-tool-url"]')).toBeNull();
      expect(q('[data-testid="vb-post-call-url"]')).toBeNull();
      expect(q('[data-testid="vb-save-data-url"]')).toBeNull();
      expect(q('[data-testid="vb-save-data-url-missing"]')).not.toBeNull();
      expect(q('[data-testid="vb-urls-missing"]')).not.toBeNull();
      expect(q('[data-testid="vb-header-name"]')).not.toBeNull();
    });

    it('copy buttons have accessible names that include what is copied', async () => {
      await setup(config());
      const btn = q('[data-testid="vb-paste"] button')!;
      expect(btn.getAttribute('aria-label')).toContain('Adres narzędzia');
    });
  });

  describe('delete', () => {
    it('needs confirmation and sends the version', async () => {
      await setup(config({ version: 5 }));
      click('[data-testid="vb-delete"]');
      expect(svc.deleteConfig).not.toHaveBeenCalled();
      svc.getConfig.mockReturnValue(of(empty()));
      (q('app-confirm-dialog .btn-danger') as HTMLElement).click();
      fixture.detectChanges();
      expect(svc.deleteConfig).toHaveBeenCalledWith(5);
      expect(q('[data-testid="vb-empty"]')).not.toBeNull();
    });
  });

  describe('accessibility basics', () => {
    it('labels every form control and has a single h1', async () => {
      await setup(config());
      expect(el().querySelectorAll('h1').length).toBe(1);
      const controls = el().querySelectorAll<HTMLElement>(
        'form input:not([type="radio"]):not([type="checkbox"]), form select',
      );
      controls.forEach((c) => {
        expect(el().querySelector(`label[for="${c.id}"]`)).not.toBeNull();
      });
      expect(q('fieldset legend')).not.toBeNull();
    });

    it('has a polite live region and a status pill with a text label', async () => {
      await setup(config());
      expect(q('[data-testid="vb-announcer"]')!.getAttribute('aria-live')).toBe('polite');
      expect(q('[data-testid="vb-status"]')!.textContent!.trim().length).toBeGreaterThan(0);
    });
  });

  describe('region change requires a new API key (FE-194)', () => {
    const select = (value: string) => {
      const el_ = q<HTMLSelectElement>('#vb-region')!;
      el_.value = value;
      el_.dispatchEvent(new Event('change'));
      fixture.detectChanges();
    };

    it('blocks the save and explains it at the key field', async () => {
      await setup(config());
      select('EU');
      expect(q('[data-testid="vb-key-region"]')).not.toBeNull();
      click('[data-testid="vb-save"]');
      await fixture.whenStable();
      expect(svc.saveConfig).not.toHaveBeenCalled();
      expect(q('#vb-api-key-error')!.textContent).toContain('Po zmianie regionu');
      expect(q('#vb-api-key')!.getAttribute('aria-invalid')).toBe('true');
      expect(document.activeElement?.id).toBe('vb-api-key');
    });

    it('saves once a key is typed', async () => {
      await setup(config());
      select('EU');
      type('#vb-api-key', 'sk_eu');
      component.onSubmit();
      expect(svc.saveConfig).toHaveBeenCalledWith(
        expect.objectContaining({ region: 'EU', apiKey: 'sk_eu' }),
      );
    });

    it('going back to the stored region lifts the requirement', async () => {
      await setup(config());
      select('EU');
      select('US');
      expect(q('[data-testid="vb-key-region"]')).toBeNull();
      component.onSubmit();
      expect(svc.saveConfig).toHaveBeenCalledTimes(1);
    });

    it('is not required when no key is stored', async () => {
      await setup(empty());
      select('EU');
      component.onSubmit();
      expect(svc.saveConfig).toHaveBeenCalledTimes(1);
    });

    it('puts a server errors.apiKey under the key field', async () => {
      await setup(config());
      svc.saveConfig.mockReturnValue(throwError(() => httpError(400, { errors: { apiKey: 'x' } })));
      select('EU');
      type('#vb-api-key', 'sk_eu');
      component.onSubmit();
      fixture.detectChanges();
      expect(q('#vb-api-key-error')!.textContent).toContain('Po zmianie regionu');
    });
  });

  describe('agentId rule (BE-330)', () => {
    it.each(['agent 1', 'agent.1', 'agęnt', 'a/b'])('rejects %s', async (value) => {
      await setup(config());
      type('#vb-agent-id', value);
      component.onSubmit();
      fixture.detectChanges();
      expect(svc.saveConfig).not.toHaveBeenCalled();
      expect(q('#vb-agent-id-error')!.textContent).toContain('tylko litery');
    });

    it('does not block saving a stored id that predates the rule', async () => {
      await setup(config({ agentId: 'legacy.id' }));
      component.form.markAsDirty();
      component.onSubmit();
      expect(svc.saveConfig).toHaveBeenCalledTimes(1);
    });
  });

  describe('test connection', () => {
    it('sends only unsaved values and the region', async () => {
      await setup(config());
      click('[data-testid="vb-test"]');
      expect(svc.testConnection).toHaveBeenCalledWith({
        apiKey: null,
        agentId: null,
        region: 'US',
      });
      type('#vb-api-key', ' sk_x ');
      type('#vb-agent-id', 'agent_new');
      click('[data-testid="vb-test"]');
      expect(svc.testConnection).toHaveBeenLastCalledWith({
        apiKey: 'sk_x',
        agentId: 'agent_new',
        region: 'US',
      });
    });

    it('does not call the API for invalid input', async () => {
      await setup(config());
      type('#vb-agent-id', 'bad id');
      click('[data-testid="vb-test"]');
      expect(svc.testConnection).not.toHaveBeenCalled();
    });

    it('sends no parallel requests', async () => {
      await setup(config());
      svc.testConnection.mockReturnValue(new Subject<VoicebotTestResult>());
      click('[data-testid="vb-test"]');
      click('[data-testid="vb-test"]');
      expect(svc.testConnection).toHaveBeenCalledTimes(1);
      expect(q('[data-testid="vb-test"]')!.getAttribute('aria-disabled')).toBe('true');
    });

    it.each([
      ['UNAUTHORIZED', 'uprawnienia'],
      ['AGENT_NOT_FOUND', 'Nie znaleziono agenta'],
      ['RATE_LIMITED', 'ElevenLabs ogranicza'],
      ['TIMEOUT', 'na czas'],
      ['UNREACHABLE', 'Nie można połączyć'],
      ['UNKNOWN', 'nieznanego powodu'],
      ['BRAND_NEW', 'nieznanego powodu'],
      ['NOT_CONFIGURED', 'Brakuje'],
    ])('shows a message for %s', async (errorCode, text) => {
      await setup(config());
      svc.testConnection.mockReturnValue(of(testResult({ success: false, errorCode })));
      click('[data-testid="vb-test"]');
      expect(q('[data-testid="vb-test-failed"]')!.textContent).toContain(text);
    });

    it('lists every warning, unknown ones included, without blocking the save', async () => {
      await setup(config());
      svc.testConnection.mockReturnValue(
        of(
          testResult({
            warnings: [
              'BURST_ENABLED',
              'QUEUEING_ENABLED',
              'AGENT_LIMIT_BELOW_OURS',
              'NO_POST_CALL_WEBHOOK',
              'TRANSCRIPT_EVENT_MISSING',
              'NEW_ONE',
            ],
          }),
        ),
      );
      click('[data-testid="vb-test"]');
      const items = el().querySelectorAll('[data-testid="vb-test-warnings"] li');
      expect(items.length).toBe(6);
      expect(items[0].textContent).toContain('burst');
      expect(items[5].textContent).toContain('NEW_ONE');
      component.form.markAsDirty();
      component.onSubmit();
      expect(svc.saveConfig).toHaveBeenCalledTimes(1);
    });

    it('drops the result when a tested value changes', async () => {
      await setup(config());
      click('[data-testid="vb-test"]');
      expect(q('[data-testid="vb-test-success"]')).not.toBeNull();
      type('#vb-agent-id', 'agent_other');
      expect(q('[data-testid="vb-test-success"]')).toBeNull();
    });

    it.each([
      [0, 'brak połączenia z serwerem'],
      [500, 'Nie udało się wykonać testu'],
      [403, 'brak uprawnień'],
    ])('keeps a request failure (%i) apart from a test result', async (status, text) => {
      await setup(config());
      svc.testConnection.mockReturnValue(throwError(() => httpError(status)));
      click('[data-testid="vb-test"]');
      expect(q('[data-testid="vb-test-request-failed"]')!.textContent).toContain(text);
      expect(q('[data-testid="vb-test-failed"]')).toBeNull();
    });

    it('429 blocks the button for the announced time', async () => {
      await setup(config());
      vi.useFakeTimers();
      svc.testConnection.mockReturnValue(
        throwError(() => httpError(429, { retryAfterSeconds: 40 })),
      );
      click('[data-testid="vb-test"]');
      expect(q('[data-testid="vb-test-request-failed"]')!.textContent).toContain('40 s');
      const button = q<HTMLButtonElement>('[data-testid="vb-test"]')!;
      // aria-disabled, not disabled: the focus stays on the button.
      expect(button.disabled).toBe(false);
      expect(button.getAttribute('aria-disabled')).toBe('true');
      click('[data-testid="vb-test"]');
      expect(svc.testConnection).toHaveBeenCalledTimes(1);
      vi.advanceTimersByTime(40_000);
      fixture.detectChanges();
      expect(button.getAttribute('aria-disabled')).toBeNull();
      expect(el().textContent).toContain('Możesz ponownie przetestować');
    });

    it('a 400 marks the field', async () => {
      await setup(config());
      svc.testConnection.mockReturnValue(
        throwError(() => httpError(400, { errors: { agentId: 'x' } })),
      );
      click('[data-testid="vb-test"]');
      expect(q('#vb-agent-id')!.getAttribute('aria-invalid')).toBe('true');
    });

    it('drops the result after the configuration is deleted', async () => {
      await setup(config());
      click('[data-testid="vb-test"]');
      expect(q('[data-testid="vb-test-success"]')).not.toBeNull();
      svc.getConfig.mockReturnValue(of(empty()));
      click('[data-testid="vb-delete"]');
      (q('app-confirm-dialog .btn-danger') as HTMLElement).click();
      fixture.detectChanges();
      expect(q('[data-testid="vb-empty"]')).not.toBeNull();
      expect(q('[data-testid="vb-test-success"]')).toBeNull();
    });

    it.each([
      ['a typed value', () => type('#vb-agent-id', 'agent_other')],
      [
        'the stored configuration',
        () => {
          svc.getConfig.mockReturnValue(of(config({ version: 5 })));
          component.reload();
          fixture.detectChanges();
        },
      ],
    ])('ignores an answer when %s changed during the request', async (_what, change) => {
      await setup(config());
      const pending = new Subject<VoicebotTestResult>();
      svc.testConnection.mockReturnValue(pending);
      click('[data-testid="vb-test"]');
      change();
      pending.next(testResult());
      pending.complete();
      fixture.detectChanges();
      expect(q('[data-testid="vb-test-success"]')).toBeNull();
      expect(component.testRequest()).toBeDefined();
      expect(q('[data-testid="vb-test"]')!.getAttribute('aria-disabled')).toBeNull();
    });

    it('without the AI permission test and usage are disabled and call nothing', async () => {
      await setup(config({ aiAgentsAllowed: false }));
      expect(q<HTMLButtonElement>('[data-testid="vb-test"]')!.disabled).toBe(true);
      expect(q<HTMLButtonElement>('[data-testid="vb-usage-refresh"]')!.disabled).toBe(true);
      expect(q('[data-testid="vb-usage-disabled"]')).not.toBeNull();
      expect(svc.getUsage).not.toHaveBeenCalled();
      expect(svc.testConnection).not.toHaveBeenCalled();
    });
  });
});
