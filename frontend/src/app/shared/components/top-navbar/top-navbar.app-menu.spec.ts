import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslocoService, TranslocoTestingModule } from '@jsverse/transloco';
import { BehaviorSubject, firstValueFrom } from 'rxjs';
import pl from '../../../../../public/i18n/pl.json';
import { VERSION } from '../../../../environments/version';
import { AuthService } from '../../../core/services/auth.service';
import { LanguageService } from '../../../core/services/language.service';
import { ThemeService } from '../../../core/services/theme.service';
import { AgentKpiService } from '../../services/agent-kpi.service';
import { TopNavbarComponent } from './top-navbar.component';

describe('TopNavbarComponent app menu', () => {
  let fixture: ComponentFixture<TopNavbarComponent>;
  let root: HTMLElement;
  const setMode = vi.fn();
  const setLanguage = vi.fn();

  beforeEach(async () => {
    setMode.mockClear();
    setLanguage.mockClear();
    TestBed.configureTestingModule({
      imports: [
        TopNavbarComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl } as never,
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        provideRouter([{ path: '**', children: [] }]),
        {
          provide: AuthService,
          useValue: {
            currentRole: signal('SUPERVISOR'),
            currentPayload: signal({ email: 'u@example.com' }),
            currentTenantName: signal(null),
            logout: vi.fn(),
          },
        },
        { provide: ThemeService, useValue: { mode: signal('dark'), setMode } },
        { provide: AgentKpiService, useValue: { kpi$: new BehaviorSubject(null) } },
        { provide: LanguageService, useValue: { currentLang: signal('pl'), setLanguage } },
      ],
    });
    await TestBed.compileComponents();
    await firstValueFrom(TestBed.inject(TranslocoService).load('pl'));
    fixture = TestBed.createComponent(TopNavbarComponent);
    root = fixture.nativeElement as HTMLElement;
    document.body.appendChild(root);
    fixture.detectChanges();
    await fixture.whenStable();
  });

  afterEach(() => {
    root.remove();
    document.body.innerHTML = '';
  });

  const trigger = () => root.querySelector<HTMLButtonElement>('.app-menu__trigger')!;
  const menu = () => root.querySelector('[role="menu"]');
  const items = () => Array.from(root.querySelectorAll<HTMLElement>('[role^="menuitem"]'));

  async function open(): Promise<void> {
    trigger().click();
    fixture.detectChanges();
    await fixture.whenStable();
  }

  it('is closed by default and exposes menu ARIA on the trigger', () => {
    expect(menu()).toBeNull();
    expect(trigger().getAttribute('aria-haspopup')).toBe('menu');
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
    expect(trigger().getAttribute('aria-controls')).toBeNull();
  });

  it('opens on click, focuses the checked theme item and lists theme, language, security and version', async () => {
    await open();
    expect(trigger().getAttribute('aria-expanded')).toBe('true');
    expect(trigger().getAttribute('aria-controls')).toBe('cc-app-menu');
    expect(menu()?.id).toBe('cc-app-menu');
    const radios = root.querySelectorAll('[role="menuitemradio"]');
    expect(radios).toHaveLength(3 + 4);
    expect(root.querySelector('[role="menuitem"]')?.getAttribute('href')).toBe(
      '/supervisor/account/security',
    );
    expect(root.querySelector('.app-menu__version')?.textContent).toContain(VERSION.version);
    expect(document.activeElement).toBe(items()[2]); // checked theme (dark)
    const checked = Array.from(radios).filter((r) => r.getAttribute('aria-checked') === 'true');
    expect(checked).toHaveLength(2); // dark theme + pl
  });

  it('closes on Escape and returns focus to the trigger', async () => {
    await open();
    menu()!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    fixture.detectChanges();
    expect(menu()).toBeNull();
    expect(document.activeElement).toBe(trigger());
  });

  it('closes on outside click but not on a click inside', async () => {
    await open();
    items()[0].click();
    fixture.detectChanges();
    expect(menu()).not.toBeNull();
    document.body.click();
    fixture.detectChanges();
    expect(menu()).toBeNull();
  });

  it('moves focus with arrow keys, wrapping around', async () => {
    await open();
    const all = items();
    const press = (key: string) =>
      menu()!.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));
    press('Home');
    expect(document.activeElement).toBe(all[0]);
    press('ArrowDown');
    expect(document.activeElement).toBe(all[1]);
    press('ArrowUp');
    press('ArrowUp');
    expect(document.activeElement).toBe(all[all.length - 1]);
    press('Home');
    expect(document.activeElement).toBe(all[0]);
    press('End');
    expect(document.activeElement).toBe(all[all.length - 1]);
  });

  it('theme and language selection call the existing services', async () => {
    await open();
    const radios = Array.from(root.querySelectorAll<HTMLElement>('[role="menuitemradio"]'));
    radios[0].click();
    expect(setMode).toHaveBeenCalledWith('light');
    radios[4].click();
    expect(setLanguage).toHaveBeenCalledWith('en');
  });

  it('closes after choosing account security', async () => {
    await open();
    root.querySelector<HTMLElement>('[role="menuitem"]')!.click();
    fixture.detectChanges();
    expect(menu()).toBeNull();
  });

  it('no longer renders the theme switcher, language switcher or security button in the bar', () => {
    expect(root.querySelector('.theme-switcher')).toBeNull();
    expect(root.querySelector('app-language-switcher')).toBeNull();
    expect(root.querySelector('.navbar__account')).toBeNull();
    expect(root.querySelector('.navbar__logout')).not.toBeNull();
  });

  it('hamburger still emits toggleSidenav', () => {
    const spy = vi.fn();
    fixture.componentInstance.toggleSidenav.subscribe(spy);
    root.querySelector<HTMLButtonElement>('.navbar__hamburger')!.click();
    expect(spy).toHaveBeenCalledOnce();
  });
});
