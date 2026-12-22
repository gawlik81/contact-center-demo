import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  isDevMode,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { DecimalPipe, NgClass } from '@angular/common';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router } from '@angular/router';
import { filter, map } from 'rxjs';
import { TranslocoModule, TranslocoService } from '@jsverse/transloco';
import { AuthService } from '../../../core/services/auth.service';
import { UserRole } from '../../../core/models/jwt-payload.model';
import { LogoComponent } from '../logo/logo.component';
import { LanguageService } from '../../../core/services/language.service';
import { SUPPORTED_LANGUAGES, SupportedLanguage } from '../../../core/models/language.model';
import { VERSION } from '../../../../environments/version';
import { LANGUAGE_FLAGS } from '../language-switcher/language-switcher.component';
import { ThemeService, ThemeMode } from '../../../core/services/theme.service';
import { AgentKpiService } from '../../services/agent-kpi.service';
import { AgentKpiResponse } from '../../models/agent-kpi.model';
import {
  formatHoursMinutes,
  formatMinSec,
  splitHoursMinutes,
  splitMinSec,
} from '../../utils/duration-format.util';
import { BRAND } from '../../../core/brand';
import { AgentStatusSwitcherComponent } from '../../../features/agent/components/agent-status-switcher/agent-status-switcher.component';

@Component({
  selector: 'cc-top-navbar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NgClass, DecimalPipe, LogoComponent, TranslocoModule, AgentStatusSwitcherComponent],
  host: {
    '(document:click)': 'onDocumentClick($event)',
  },
  templateUrl: './top-navbar.component.html',
  styleUrl: './top-navbar.component.scss',
})
export class TopNavbarComponent {
  protected readonly auth = inject(AuthService);
  private readonly transloco = inject(TranslocoService);
  protected readonly theme = inject(ThemeService);
  private readonly agentKpiService = inject(AgentKpiService);

  /** Latest KPI snapshot — null until first successful response or on HTTP error. */
  protected readonly kpi = toSignal<AgentKpiResponse | null>(this.agentKpiService.kpi$, {
    initialValue: null,
  });

  protected readonly brand = BRAND;

  private readonly router = inject(Router);

  /** Current URL, kept in a signal so OnPush re-evaluates after every navigation. */
  private readonly url = toSignal(
    this.router.events.pipe(
      filter((e): e is NavigationEnd => e instanceof NavigationEnd),
      map((e) => e.urlAfterRedirects),
    ),
    { initialValue: this.router.url },
  );

  /**
   * FE-134: the agent status switcher is shown to the AGENT role on every `/agent/*` page (and
   * only there), so the top bar stays unchanged for supervisor and admin.
   */
  protected readonly showAgentStatus = computed(
    () => this.auth.currentRole() === 'AGENT' && /^\/agent(\/|\?|#|$)/.test(this.url()),
  );

  /**
   * "Account security" (FE-204) lives under the current role's shell, so the shell (and e.g. the
   * agent's open call) stays alive while the page is open.
   */
  protected readonly accountSecurityLink = computed(() => {
    switch (this.auth.currentRole()) {
      case 'SUPER_ADMIN':
        return '/admin/account/security';
      case 'ADMIN':
      case 'SUPERVISOR':
        return '/supervisor/account/security';
      case 'AGENT':
        return '/agent/account/security';
      default:
        return null;
    }
  });

  protected readonly accountSecurityActive = computed(
    () => this.url().split(/[?#]/)[0] === this.accountSecurityLink(),
  );

  /** Plain link semantics (middle click, new tab) with in-app navigation on a normal click. */
  protected onOpenAccountSecurity(event: MouseEvent, link: string): void {
    if (
      event.defaultPrevented ||
      event.button !== 0 ||
      event.ctrlKey ||
      event.metaKey ||
      event.shiftKey
    ) {
      return;
    }
    event.preventDefault();
    this.closeMenu(true);
    void this.router.navigateByUrl(link);
  }

  /** Whether the sidenav is currently open (used for aria-expanded) */
  readonly sidenavOpen = input<boolean>(false);

  /** Emits when the hamburger button is clicked */
  readonly toggleSidenav = output<void>();

  onToggleSidenav(): void {
    this.toggleSidenav.emit();
  }

  protected readonly formatMinSec = formatMinSec;
  protected readonly formatHoursMinutes = formatHoursMinutes;

  /** Active language, used only to pick the plural category (translation is done by the pipe). */
  private readonly lang = toSignal(this.transloco.langChanges$, {
    initialValue: this.transloco.getActiveLang(),
  });

  /** Plural rules per language (built once per language change, not on every recompute). */
  private readonly pluralRules = computed(() => new Intl.PluralRules(this.lang()));

  // i18n note: all four plural keys exist in every language on purpose. top-navbar.kpi-layout.spec
  // types en/de/uk by the shape of pl.json, so key sets must match; en/de never select few/many.
  /**
   * Work time for assistive tech as translation parts, e.g. "3 godziny" + "45 minut".
   * Only keys and counts live here; the `transloco` pipe in the template resolves the text and
   * re-renders once the language file has loaded. Zero parts are dropped ("45 minut", "1 godzina"),
   * except a lone "0 minut" so the value is never empty.
   */
  protected readonly workTimeParts = computed(() => {
    const seconds = this.kpi()?.workTimeSeconds;
    if (seconds == null) return [];
    const { hours, minutes } = splitHoursMinutes(seconds);
    const rules = this.pluralRules();
    const parts: { key: string; count: number }[] = [];
    if (hours > 0) {
      parts.push({ key: `agent.desktop.kpiWorkTimeHours_${rules.select(hours)}`, count: hours });
    }
    if (minutes > 0 || hours === 0) {
      parts.push({
        key: `agent.desktop.kpiWorkTimeMinutes_${rules.select(minutes)}`,
        count: minutes,
      });
    }
    return parts;
  });

  /** AHT split for the screen-reader text ("3 min 5 s"); units are invariant abbreviations. */
  protected readonly ahtParts = computed(() => {
    const k = this.kpi();
    return k ? splitMinSec(k.avgHandleTimeSeconds) : null;
  });

  onLogout(): void {
    this.auth.logout();
  }

  setTheme(mode: ThemeMode): void {
    this.theme.setMode(mode);
  }

  // ── App menu (theme, language, account security, version) ──────────────────────────────────

  private readonly languageService = inject(LanguageService);
  private readonly injector = inject(Injector);
  private readonly menuRoot = viewChild<ElementRef<HTMLElement>>('appMenu');
  private readonly menuTrigger = viewChild<ElementRef<HTMLButtonElement>>('menuTrigger');

  protected readonly menuOpen = signal(false);
  protected readonly languages: SupportedLanguage[] = SUPPORTED_LANGUAGES;
  protected readonly flags = LANGUAGE_FLAGS;
  protected readonly currentLang = this.languageService.currentLang;
  /** Branch name is a developer detail: shown only in dev builds. */
  protected readonly appVersion = isDevMode()
    ? `${VERSION.version} (${VERSION.branch})`
    : VERSION.version;
  protected readonly themeOptions: { mode: ThemeMode; labelKey: string }[] = [
    { mode: 'light', labelKey: 'nav.themeLight' },
    { mode: 'auto', labelKey: 'nav.themeAuto' },
    { mode: 'dark', labelKey: 'nav.themeDark' },
  ];

  protected toggleMenu(): void {
    if (this.menuOpen()) {
      this.closeMenu(true);
    } else {
      this.openMenu();
    }
  }

  protected onTriggerArrow(event: Event): void {
    event.preventDefault();
    if (!this.menuOpen()) this.openMenu();
  }

  private openMenu(): void {
    this.menuOpen.set(true);
    afterNextRender(
      () => {
        const items = this.menuItems();
        const checkedTheme = items.find(
          (el) =>
            el.getAttribute('role') === 'menuitemradio' &&
            el.getAttribute('aria-checked') === 'true',
        );
        (checkedTheme ?? items[0])?.focus();
      },
      { injector: this.injector },
    );
  }

  private closeMenu(restoreFocus: boolean): void {
    this.menuOpen.set(false);
    if (restoreFocus) this.menuTrigger()?.nativeElement.focus();
  }

  private menuItems(): HTMLElement[] {
    const root = this.menuRoot()?.nativeElement;
    return root ? Array.from(root.querySelectorAll<HTMLElement>('[role^="menuitem"]')) : [];
  }

  protected onMenuKeydown(event: KeyboardEvent): void {
    const items = this.menuItems();
    if (!items.length) return;
    const index = items.indexOf(document.activeElement as HTMLElement);
    let next: number;
    switch (event.key) {
      case 'ArrowDown':
        next = (index + 1) % items.length;
        break;
      case 'ArrowUp':
        next = (index - 1 + items.length) % items.length;
        break;
      case 'Home':
        next = 0;
        break;
      case 'End':
        next = items.length - 1;
        break;
      case 'Tab':
        // Hand focus back to the trigger (default not prevented) so tabbing continues from it.
        this.closeMenu(true);
        return;
      default:
        return;
    }
    event.preventDefault();
    items[next].focus();
  }

  protected onEscape(): void {
    if (this.menuOpen()) this.closeMenu(true);
  }

  protected onDocumentClick(event: MouseEvent): void {
    if (!this.menuOpen()) return;
    const root = this.menuRoot()?.nativeElement;
    if (root && !root.contains(event.target as Node)) this.closeMenu(false);
  }

  protected selectLanguage(lang: SupportedLanguage): void {
    this.languageService.setLanguage(lang);
  }

  getRoleBadgeClass(role: UserRole | null): string {
    switch (role) {
      case 'SUPER_ADMIN':
        return 'badge badge--super-admin';
      case 'ADMIN':
        return 'badge badge--admin';
      case 'SUPERVISOR':
        return 'badge badge--supervisor';
      case 'AGENT':
        return 'badge badge--agent';
      default:
        return 'badge';
    }
  }

  getRoleLabel(role: UserRole | null): string {
    switch (role) {
      case 'SUPER_ADMIN':
        return this.transloco.translate('role.superAdmin');
      case 'ADMIN':
        return this.transloco.translate('role.admin');
      case 'SUPERVISOR':
        return this.transloco.translate('role.supervisor');
      case 'AGENT':
        return this.transloco.translate('role.agent');
      default:
        return '';
    }
  }
}
