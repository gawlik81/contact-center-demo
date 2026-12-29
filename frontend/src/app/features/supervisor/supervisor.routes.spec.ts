import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, provideRouter, Router } from '@angular/router';
import { AuthService } from '../../core/services/auth.service';
import { BreadcrumbService } from '../../core/services/breadcrumb.service';
import { AiConfigComponent } from './pages/ai-config/ai-config.component';
import { MobileAppPageComponent } from './pages/settings/mobile-app/mobile-app-page.component';
import { VoicebotPageComponent } from './pages/settings/voicebot/voicebot-page.component';
import { SUPERVISOR_ROUTES } from './supervisor.routes';

/** FE-192: guards and breadcrumbs of the AI configuration group. No outlet, so no component is instantiated. */
describe('SUPERVISOR_ROUTES ai-config group (FE-192)', () => {
  let role: string | null;
  let router: Router;

  beforeEach(() => {
    role = 'ADMIN';
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          { path: 'supervisor', children: SUPERVISOR_ROUTES },
          { path: 'forbidden', children: [] },
        ]),
        { provide: AuthService, useValue: { getUserRole: () => role } },
      ],
    });
    router = TestBed.inject(Router);
  });

  function leaf(): ActivatedRouteSnapshot {
    let r = router.routerState.snapshot.root;
    while (r.firstChild) r = r.firstChild;
    return r;
  }

  it('redirects SUPERVISOR from ai-config to /forbidden', async () => {
    role = 'SUPERVISOR';
    await router.navigateByUrl('/supervisor/settings/ai-config');
    expect(router.url).toBe('/forbidden');
  });

  it('redirects SUPERVISOR from ai-config/voicebot to /forbidden', async () => {
    role = 'SUPERVISOR';
    await router.navigateByUrl('/supervisor/settings/ai-config/voicebot');
    expect(router.url).toBe('/forbidden');
  });

  it('lets ADMIN reach the voicebot page', async () => {
    await router.navigateByUrl('/supervisor/settings/ai-config/voicebot');
    expect(router.url).toBe('/supervisor/settings/ai-config/voicebot');
    const component = await leaf().routeConfig?.loadComponent?.();
    expect(component).toBe(VoicebotPageComponent);
  });

  it('lets ADMIN, but not SUPERVISOR, reach the mobile app settings (FE-219)', async () => {
    await router.navigateByUrl('/supervisor/settings/mobile-app');
    expect(await leaf().routeConfig?.loadComponent?.()).toBe(MobileAppPageComponent);

    role = 'SUPERVISOR';
    await router.navigateByUrl('/forbidden');
    await router.navigateByUrl('/supervisor/settings/mobile-app');
    expect(router.url).toBe('/forbidden');
  });

  it('keeps the legacy ai-config URL resolving to the summaries page for ADMIN', async () => {
    await router.navigateByUrl('/supervisor/settings/ai-config');
    expect(router.url).toBe('/supervisor/settings/ai-config');
    const component = await leaf().routeConfig?.loadComponent?.();
    expect(component).toBe(AiConfigComponent);
  });

  it('shows one breadcrumb per level on the legacy URL, without a duplicated "Konfiguracja AI"', async () => {
    const crumbs = TestBed.inject(BreadcrumbService);
    await router.navigateByUrl('/supervisor/settings/ai-config');
    expect(crumbs.breadcrumbs().map((c) => c.label)).toEqual([
      'role.supervisor',
      'nav.configuration',
      'nav.settingsAiConfig',
      'nav.settingsAiSummaries',
    ]);
  });

  it('shows Konfiguracja AI > Voicebot breadcrumbs on the voicebot page', async () => {
    const crumbs = TestBed.inject(BreadcrumbService);
    await router.navigateByUrl('/supervisor/settings/ai-config/voicebot');
    expect(crumbs.breadcrumbs().map((c) => c.label)).toEqual([
      'role.supervisor',
      'nav.configuration',
      'nav.settingsAiConfig',
      'nav.settingsAiVoicebot',
    ]);
  });
});
