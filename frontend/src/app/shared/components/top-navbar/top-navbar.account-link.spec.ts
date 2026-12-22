import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslocoService, TranslocoTestingModule } from '@jsverse/transloco';
import { BehaviorSubject, firstValueFrom } from 'rxjs';
import pl from '../../../../../public/i18n/pl.json';
import { AuthService } from '../../../core/services/auth.service';
import { LanguageService } from '../../../core/services/language.service';
import { ThemeService } from '../../../core/services/theme.service';
import { AgentKpiService } from '../../services/agent-kpi.service';
import { TopNavbarComponent } from './top-navbar.component';

@Component({ template: '', changeDetection: ChangeDetectionStrategy.OnPush })
class BlankComponent {}

describe('TopNavbarComponent account security link (FE-204)', () => {
  async function linkFor(role: string | null): Promise<HTMLAnchorElement | null> {
    TestBed.configureTestingModule({
      imports: [
        TopNavbarComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl } as never,
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        provideRouter([{ path: '**', component: BlankComponent }]),
        {
          provide: AuthService,
          useValue: {
            currentRole: signal(role),
            currentPayload: signal({ email: 'u@example.com' }),
            currentTenantName: signal(null),
            logout: vi.fn(),
          },
        },
        { provide: ThemeService, useValue: { mode: signal('auto'), setMode: vi.fn() } },
        { provide: AgentKpiService, useValue: { kpi$: new BehaviorSubject(null) } },
        { provide: LanguageService, useValue: { currentLang: signal('pl'), setLanguage: vi.fn() } },
      ],
    });
    await TestBed.compileComponents();
    await firstValueFrom(TestBed.inject(TranslocoService).load('pl'));
    const fixture = TestBed.createComponent(TopNavbarComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;
    root.querySelector<HTMLButtonElement>('.app-menu__trigger')!.click();
    fixture.detectChanges();
    return root.querySelector<HTMLAnchorElement>('a[role="menuitem"]');
  }

  it.each([
    ['SUPER_ADMIN', '/admin/account/security'],
    ['ADMIN', '/supervisor/account/security'],
    ['SUPERVISOR', '/supervisor/account/security'],
    ['AGENT', '/agent/account/security'],
  ])('%s gets a link to %s with an accessible name', async (role, href) => {
    const link = await linkFor(role);
    expect(link).not.toBeNull();
    expect(link!.getAttribute('href')).toBe(href);
    expect(link!.textContent?.trim()).toBe('Bezpieczeństwo konta');
  });
});
