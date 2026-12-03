import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { vi } from 'vitest';
import pl from '../../../../../public/i18n/pl.json';
import { AppUpdateService } from '../../../core/services/app-update.service';
import { AppUpdateBannerComponent } from './app-update-banner.component';

describe('AppUpdateBannerComponent (FE-179)', () => {
  const updateAvailable = signal(false);
  const svc = { updateAvailable, reload: vi.fn(), dismiss: vi.fn() };

  beforeEach(() => {
    updateAvailable.set(false);
    svc.reload.mockReset();
    svc.dismiss.mockReset();
    TestBed.configureTestingModule({
      imports: [
        AppUpdateBannerComponent,
        TranslocoTestingModule.forRoot({
          langs: { pl },
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [{ provide: AppUpdateService, useValue: svc }],
    });
  });

  it('renders nothing until an update is flagged', async () => {
    const f = TestBed.createComponent(AppUpdateBannerComponent);
    await f.whenStable();
    expect((f.nativeElement as HTMLElement).querySelector('button')).toBeNull();
  });

  it('shows the message and wires refresh / dismiss', async () => {
    updateAvailable.set(true);
    const f = TestBed.createComponent(AppUpdateBannerComponent);
    await f.whenStable();
    const el = f.nativeElement as HTMLElement;
    expect(el.textContent).toContain('Dostępna nowa wersja aplikacji — odśwież stronę');
    const [refresh, dismiss] = Array.from(el.querySelectorAll('button'));
    refresh.click();
    dismiss.click();
    expect(svc.reload).toHaveBeenCalledTimes(1);
    expect(svc.dismiss).toHaveBeenCalledTimes(1);
    expect(dismiss.getAttribute('aria-label')).toBe(pl.common.appUpdate.dismiss);
  });
});
