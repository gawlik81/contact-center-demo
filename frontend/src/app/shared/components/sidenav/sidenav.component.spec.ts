import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { of } from 'rxjs';
import { AuthService } from '../../../core/services/auth.service';
import { AdminMetricsService } from '../../../features/admin/services/admin-metrics.service';
import { RetentionService } from '../../../features/supervisor/services/retention.service';
import { SidenavComponent } from './sidenav.component';

const KEY = 'cc_sidenav_collapsed_v2';
const LEGACY_KEY = 'cc_sidenav_collapsed';

describe('SidenavComponent collapsed default (FE-123)', () => {
  let role: ReturnType<typeof signal<string | null>>;

  function create(width: number): SidenavComponent {
    vi.stubGlobal('innerWidth', width);
    return TestBed.runInInjectionContext(() => new SidenavComponent());
  }

  beforeEach(() => {
    localStorage.clear();
    role = signal<string | null>('AGENT');
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: { currentRole: role } },
        { provide: AdminMetricsService, useValue: {} },
        { provide: RetentionService, useValue: { pendingDeletionCategoryCount$: of(0) } },
        {
          provide: Router,
          useValue: { url: '/agent/desktop', events: of(), isActive: () => false },
        },
      ],
    });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    localStorage.clear();
  });

  it('starts as the icon rail for an agent on a laptop-width window', () => {
    expect(create(1334).isCollapsed()).toBe(true);
    expect(create(1440).isCollapsed()).toBe(true);
  });

  it('starts expanded for an agent on a wide window', () => {
    expect(create(1920).isCollapsed()).toBe(false);
  });

  it('keeps supervisor and admin expanded at laptop width (R2)', () => {
    role.set('SUPERVISOR');
    expect(create(1334).isCollapsed()).toBe(false);
    role.set('ADMIN');
    expect(create(1334).isCollapsed()).toBe(false);
  });

  it('a stored choice always wins over the derived default', () => {
    localStorage.setItem(KEY, 'false');
    expect(create(1334).isCollapsed()).toBe(false);
    localStorage.setItem(KEY, 'true');
    expect(create(1920).isCollapsed()).toBe(true);
  });

  it('does not freeze the derived default as a user choice, but stores a toggle', () => {
    const nav = create(1334);
    TestBed.tick();
    expect(localStorage.getItem(KEY)).toBeNull();
    nav.toggleCollapsed();
    expect(localStorage.getItem(KEY)).toBe('false');
  });

  it('ignores and removes the legacy key (it was written on every mount, also as false)', () => {
    localStorage.setItem(LEGACY_KEY, 'false');
    expect(create(1334).isCollapsed()).toBe(true); // agent rail default still applies
    expect(localStorage.getItem(LEGACY_KEY)).toBeNull();
    expect(localStorage.getItem(KEY)).toBeNull();
  });
});

describe('SidenavComponent nested AI configuration group (FE-192)', () => {
  @Component({ template: '', changeDetection: ChangeDetectionStrategy.OnPush })
  class DummyComponent {}

  let role: ReturnType<typeof signal<string | null>>;
  let router: Router;

  async function setup(
    r: string,
    url = '/supervisor/dashboard',
    collapsed = false,
  ): Promise<{ fixture: ComponentFixture<SidenavComponent>; el: HTMLElement }> {
    role = signal<string | null>(r);
    TestBed.configureTestingModule({
      imports: [
        TranslocoTestingModule.forRoot({
          langs: {
            pl: {
              nav: {
                configuration: 'Konfiguracja',
                settingsAiConfig: 'Konfiguracja AI',
                settingsAiSummaries: 'Podsumowania rozmów',
                settingsAiVoicebot: 'Voicebot',
              },
            },
          },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        provideRouter([{ path: '**', component: DummyComponent }]),
        { provide: AuthService, useValue: { currentRole: role } },
        { provide: AdminMetricsService, useValue: { alertCount$: of(0) } },
        { provide: RetentionService, useValue: { pendingDeletionCategoryCount$: of(0) } },
      ],
    });
    router = TestBed.inject(Router);
    await router.navigateByUrl(url);
    localStorage.setItem(KEY, String(collapsed));
    const fixture = TestBed.createComponent(SidenavComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    return { fixture, el: fixture.nativeElement as HTMLElement };
  }

  const button = (el: HTMLElement, label: string): HTMLButtonElement | undefined =>
    Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find(
      (b) => b.getAttribute('aria-label') === label,
    );

  afterEach(() => localStorage.clear());

  it('ADMIN sees both AI children; expanding the group shows them with aria-expanded', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/settings/ai-config');
    const group = button(el, 'Konfiguracja AI');
    expect(group?.getAttribute('aria-expanded')).toBe('true');
    const links = Array.from(el.querySelectorAll('a')).map((a) => a.getAttribute('href'));
    expect(links).toContain('/supervisor/settings/ai-config');
    expect(links).toContain('/supervisor/settings/ai-config/voicebot');
    expect(links).toContain('/supervisor/settings/mobile-app');
    fixture.destroy();
  });

  it('marks the active child with aria-current and auto-expands both levels for the voicebot URL', async () => {
    const { el } = await setup('ADMIN', '/supervisor/settings/ai-config/voicebot');
    const current = el.querySelectorAll('a[aria-current="page"]');
    expect(current.length).toBe(1);
    expect(current[0].getAttribute('href')).toBe('/supervisor/settings/ai-config/voicebot');
    expect(button(el, 'Konfiguracja')?.getAttribute('aria-expanded')).toBe('true');
    expect(button(el, 'Konfiguracja AI')?.getAttribute('aria-expanded')).toBe('true');
  });

  it('keeps the legacy address active as "Podsumowania rozmów" only', async () => {
    const { el } = await setup('ADMIN', '/supervisor/settings/ai-config');
    const current = el.querySelectorAll('a[aria-current="page"]');
    expect(current.length).toBe(1);
    expect(current[0].getAttribute('href')).toBe('/supervisor/settings/ai-config');
  });

  it('SUPERVISOR sees neither the AI group nor the voicebot link', async () => {
    const { el, fixture } = await setup('SUPERVISOR', '/supervisor/settings/email-templates');
    const config = fixture.componentInstance
      .navItems()
      .find((i) => i.label === 'nav.configuration');
    expect(config).toBeDefined();
    const labels = (config?.children ?? []).map((c) => c.label);
    expect(labels.length).toBeGreaterThan(0);
    expect(labels).not.toContain('nav.settingsAiConfig');
    expect(labels).not.toContain('nav.settingsMobileApp');
    expect(el.querySelector('a[href*="ai-config"]')).toBeNull();
    expect(button(el, 'Konfiguracja AI')).toBeUndefined();
  });

  it('a group holding the active route can be collapsed by hand and aria-expanded follows', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/settings/ai-config/voicebot');
    const group = button(el, 'Konfiguracja AI') as HTMLButtonElement;
    expect(group.getAttribute('aria-expanded')).toBe('true');
    expect(group.getAttribute('aria-controls')).toBeTruthy();
    expect(el.querySelector('#' + group.getAttribute('aria-controls'))).not.toBeNull();
    group.click();
    fixture.detectChanges();
    expect(button(el, 'Konfiguracja AI')?.getAttribute('aria-expanded')).toBe('false');
    expect(button(el, 'Konfiguracja AI')?.hasAttribute('aria-controls')).toBe(false);
    expect(el.querySelector('a[href$="/ai-config/voicebot"]')).toBeNull();
    button(el, 'Konfiguracja AI')?.click();
    fixture.detectChanges();
    expect(button(el, 'Konfiguracja AI')?.getAttribute('aria-expanded')).toBe('true');
  });

  it('ArrowLeft on a leaf focuses its group; Home and End jump to first and last item', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/settings/ai-config/voicebot');
    document.body.appendChild(el);
    const leaf = el.querySelector<HTMLElement>('a[href$="/ai-config/voicebot"]') as HTMLElement;
    leaf.focus();
    leaf.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true }));
    expect(document.activeElement).toBe(button(el, 'Konfiguracja AI'));
    leaf.dispatchEvent(new KeyboardEvent('keydown', { key: 'Home', bubbles: true }));
    const all = Array.from(
      el.querySelectorAll<HTMLElement>('.sidenav__list a, .sidenav__list button'),
    );
    expect(document.activeElement).toBe(all[0]);
    leaf.dispatchEvent(new KeyboardEvent('keydown', { key: 'End', bubbles: true }));
    expect(document.activeElement).toBe(all[all.length - 1]);
    fixture.detectChanges();
    el.remove();
  });

  it('toggles a nested group closed and open from an inactive page', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/settings/email-templates');
    const config = button(el, 'Konfiguracja');
    expect(config?.getAttribute('aria-expanded')).toBe('true');
    const group = button(el, 'Konfiguracja AI');
    expect(group?.getAttribute('aria-expanded')).toBe('false');
    expect(el.querySelector('a[href$="/ai-config/voicebot"]')).toBeNull();
    group?.click();
    fixture.detectChanges();
    expect(button(el, 'Konfiguracja AI')?.getAttribute('aria-expanded')).toBe('true');
    expect(el.querySelector('a[href$="/ai-config/voicebot"]')).not.toBeNull();
  });

  it('ArrowRight expands, ArrowDown moves focus, Escape returns focus to the group', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/settings/email-templates');
    document.body.appendChild(el);
    const group = button(el, 'Konfiguracja AI') as HTMLButtonElement;
    group.focus();
    group.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
    fixture.detectChanges();
    group.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
    const first = el.querySelector<HTMLElement>('a[href="/supervisor/settings/ai-config"]');
    expect(document.activeElement).toBe(first);
    first?.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    expect(document.activeElement).toBe(group);
    el.remove();
  });

  const flyout = (el: HTMLElement): HTMLElement | null => el.querySelector('.sidenav-flyout');

  it('collapsed rail: clicking a group opens a flyout and keeps the rail collapsed', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/dashboard', true);
    const nav = fixture.componentInstance;
    expect(nav.isCollapsed()).toBe(true);
    expect(flyout(el)).toBeNull();
    const group = button(el, 'Konfiguracja') as HTMLButtonElement;
    expect(group.getAttribute('aria-expanded')).toBe('false');
    expect(group.getAttribute('aria-haspopup')).toBe('true');
    expect(group.hasAttribute('title')).toBe(false);
    group.click();
    fixture.detectChanges();
    expect(nav.isCollapsed()).toBe(true);
    const fly = flyout(el) as HTMLElement;
    expect(fly).not.toBeNull();
    expect(fly.querySelector('a[href="/supervisor/settings/email-templates"]')).not.toBeNull();
    expect(fly.querySelector('.sidenav-flyout__title')?.textContent).toContain('Konfiguracja');
    expect(group.getAttribute('aria-expanded')).toBe('true');
    expect(group.getAttribute('aria-controls')).toBe(fly.id);
    // a second click on a click-opened flyout closes it
    group.click();
    fixture.detectChanges();
    expect(flyout(el)).toBeNull();
    expect(nav.isCollapsed()).toBe(true);
  });

  it('collapsed rail: ArrowRight opens the flyout and focuses its first item', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/dashboard', true);
    document.body.appendChild(el);
    const group = button(el, 'Konfiguracja') as HTMLButtonElement;
    group.focus();
    group.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(fixture.componentInstance.isCollapsed()).toBe(true);
    const fly = flyout(el) as HTMLElement;
    expect(fly).not.toBeNull();
    expect(document.activeElement).toBe(fly.querySelector('a'));
    el.remove();
  });

  it('collapsed rail: Escape closes the flyout and focuses the group button', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/dashboard', true);
    document.body.appendChild(el);
    const group = button(el, 'Konfiguracja') as HTMLButtonElement;
    group.click();
    fixture.detectChanges();
    await fixture.whenStable();
    const first = (flyout(el) as HTMLElement).querySelector<HTMLElement>('a') as HTMLElement;
    first.focus();
    first.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    fixture.detectChanges();
    expect(flyout(el)).toBeNull();
    expect(document.activeElement).toBe(group);
    el.remove();
  });

  it('collapsed rail: nested group expands inline inside the flyout', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/dashboard', true);
    button(el, 'Konfiguracja')?.click();
    fixture.detectChanges();
    const fly = flyout(el) as HTMLElement;
    expect(fly.querySelector('a[href$="/ai-config/voicebot"]')).toBeNull();
    fly.querySelector<HTMLButtonElement>('button[aria-label="Konfiguracja AI"]')?.click();
    fixture.detectChanges();
    expect(fly.querySelector('a[href$="/ai-config/voicebot"]')).not.toBeNull();
  });

  it('collapsed rail: hover opens after the intent delay, leaving closes after the grace period', async () => {
    vi.useFakeTimers();
    try {
      const { fixture, el } = await setup('ADMIN', '/supervisor/dashboard', true);
      const group = button(el, 'Konfiguracja') as HTMLButtonElement;
      group.dispatchEvent(new MouseEvent('mouseenter'));
      vi.advanceTimersByTime(50);
      fixture.detectChanges();
      expect(flyout(el)).toBeNull();
      vi.advanceTimersByTime(100);
      fixture.detectChanges();
      expect(flyout(el)).not.toBeNull();
      group.dispatchEvent(new MouseEvent('mouseleave'));
      vi.advanceTimersByTime(100);
      fixture.detectChanges();
      expect(flyout(el)).not.toBeNull();
      // pointer reaching the flyout cancels the pending close
      (flyout(el) as HTMLElement).dispatchEvent(new MouseEvent('mouseenter'));
      vi.advanceTimersByTime(400);
      fixture.detectChanges();
      expect(flyout(el)).not.toBeNull();
      (flyout(el) as HTMLElement).dispatchEvent(new MouseEvent('mouseleave'));
      vi.advanceTimersByTime(300);
      fixture.detectChanges();
      expect(flyout(el)).toBeNull();
      expect(fixture.componentInstance.isCollapsed()).toBe(true);
    } finally {
      vi.useRealTimers();
    }
  });

  it('collapsed rail: clicking outside closes the flyout; following a link closes it too', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/dashboard', true);
    button(el, 'Konfiguracja')?.click();
    fixture.detectChanges();
    document.body.dispatchEvent(new Event('pointerdown', { bubbles: true }));
    fixture.detectChanges();
    expect(flyout(el)).toBeNull();
    button(el, 'Konfiguracja')?.click();
    fixture.detectChanges();
    (flyout(el) as HTMLElement).querySelector<HTMLElement>('a')?.click();
    fixture.detectChanges();
    expect(flyout(el)).toBeNull();
  });

  it('expanded rail: clicking an open group closes it and keeps the rail expanded', async () => {
    const { fixture, el } = await setup('ADMIN', '/supervisor/settings/email-templates');
    expect(button(el, 'Konfiguracja')?.getAttribute('aria-expanded')).toBe('true');
    button(el, 'Konfiguracja')?.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.isCollapsed()).toBe(false);
    expect(button(el, 'Konfiguracja')?.getAttribute('aria-expanded')).toBe('false');
    expect(el.querySelector('.sidenav__submenu')).toBeNull();
  });
});
