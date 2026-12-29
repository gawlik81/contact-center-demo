import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TranslocoTestingModule } from '@jsverse/transloco';
import pl from '../../../../../../../public/i18n/pl.json';
import { environment } from '../../../../../../environments/environment';
import { AuthService } from '../../../../../core/services/auth.service';
import { MobileAppPageComponent } from './mobile-app-page.component';

describe('MobileAppPageComponent (FE-219)', () => {
  function setup(tenantId: string | null) {
    TestBed.configureTestingModule({
      imports: [
        TranslocoTestingModule.forRoot({
          langs: { pl } as never,
          translocoConfig: { availableLangs: ['pl'], defaultLang: 'pl' },
        }),
      ],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { currentTenantId: signal(tenantId) } },
      ],
    });
    const fixture = TestBed.createComponent(MobileAppPageComponent);
    fixture.detectChanges();
    return {
      fixture,
      el: fixture.nativeElement as HTMLElement,
      http: TestBed.inject(HttpTestingController),
    };
  }

  const url = `${environment.apiUrl}/tenants/tenant-from-jwt/config`;

  it('loads the tenant from the JWT under a single page heading', () => {
    const { fixture, el, http } = setup('tenant-from-jwt');
    http.expectOne(url).flush({
      mobileAppEnabled: true,
      mobileRingTimeoutSeconds: 30,
      mobilePresenceMaxSilenceMinutes: 480,
      mobileAfterContactSeconds: 30,
    });
    fixture.detectChanges();

    expect(el.querySelector('h1')!.textContent!.trim()).toBe(pl.mobileApp.title);
    expect(el.querySelector('h2')).toBeNull();
    expect(el.querySelectorAll('input').length).toBe(3);
    http.verify();
  });

  it('says that the app is disabled', () => {
    const { fixture, el, http } = setup('tenant-from-jwt');
    http.expectOne(url).flush({ mobileAppEnabled: false });
    fixture.detectChanges();

    expect(el.textContent).toContain(pl.mobileApp.disabled);
    expect(el.querySelector('input')).toBeNull();
    http.verify();
  });

  it('requests nothing without a tenant', () => {
    const { el, http } = setup(null);
    expect(el.querySelector('[role="alert"]')!.textContent).toContain(pl.mobileApp.errors.load);
    http.verify();
  });
});
