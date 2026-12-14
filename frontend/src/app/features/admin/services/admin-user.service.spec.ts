import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { environment } from '../../../../environments/environment';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';
import { AdminUserService } from './admin-user.service';

describe('AdminUserService getSkills', () => {
  it('asks the admin endpoint for the given tenant without a global error toast', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    let result: string[] = [];
    TestBed.inject(AdminUserService)
      .getSkills('t1')
      .subscribe((skills) => (result = skills));

    const http = TestBed.inject(HttpTestingController);
    const req = http.expectOne(`${environment.apiUrl}/admin/users/skills?tenantId=t1`);
    expect(req.request.method).toBe('GET');
    expect(req.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
    req.flush(['billing']);
    expect(result).toEqual(['billing']);
    http.verify();
  });
});
