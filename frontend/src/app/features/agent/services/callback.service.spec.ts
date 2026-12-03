import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { CallbackService } from './callback.service';

describe('CallbackService.listCallbacks', () => {
  let service: CallbackService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(CallbackService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('serializes status=FAILED into the query string', () => {
    service.listCallbacks({ status: 'FAILED', sortDir: 'ASC', page: 0, size: 20 }).subscribe();

    const req = http.expectOne((r) => r.url.endsWith('/dialer/callbacks'));
    expect(req.request.method).toBe('GET');
    expect(req.request.params.get('status')).toBe('FAILED');
    expect(req.request.params.get('sortDir')).toBe('ASC');
    req.flush({ content: [] });
  });

  it('omits the status parameter when no status filter is set', () => {
    service.listCallbacks({ status: null }).subscribe();

    const req = http.expectOne((r) => r.url.endsWith('/dialer/callbacks'));
    expect(req.request.params.has('status')).toBe(false);
    req.flush({ content: [] });
  });
});
