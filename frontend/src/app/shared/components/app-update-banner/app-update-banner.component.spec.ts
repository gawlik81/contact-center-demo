import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { vi } from 'vitest';
import pl from '../../../../../public/i18n/pl.json';
import { AppUpdateService } from '../../../core/services/app-update.service';
import { AppUpdateBannerComponent } from './app-update-banner.component';

describe('AppUpdateBannerComponent (FE-179)', () => {
  const updateAvailable = signal(false);
  const confirmingReload = signal(false);
  const svc = {
    updateAvailable,
    confirmingReload,
    requestReload: vi.fn(),
    cancelReload: vi.fn(),
    dismiss: vi.fn(),
  };

  beforeEach(() => {
    updateAvailable.set(false);
    confirmingReload.set(false);
    svc.requestReload.mockReset();
    svc.cancelReload.mockReset();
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
    expect(svc.requestReload).toHaveBeenCalledTimes(1);
    expect(svc.dismiss).toHaveBeenCalledTimes(1);
    expect(dismiss.getAttribute('aria-label')).toBe(pl.common.appUpdate.dismiss);
  });

  it('switches copy to a confirmation while a reload would lose data (FE-181 c)', async () => {
    updateAvailable.set(true);
    confirmingReload.set(true);
    const f = TestBed.createComponent(AppUpdateBannerComponent);
    await f.whenStable();
    const el = f.nativeElement as HTMLElement;
    expect(el.textContent).toContain(pl.common.appUpdate.confirmMessage);
    const [refresh, cancel] = Array.from(el.querySelectorAll('button'));
    expect(refresh.textContent).toContain(pl.common.appUpdate.confirmRefresh);
    expect(cancel.getAttribute('aria-label')).toBe(pl.common.appUpdate.cancel);
    cancel.click();
    expect(svc.cancelReload).toHaveBeenCalledTimes(1);
    expect(svc.dismiss).not.toHaveBeenCalled();
  });
});
