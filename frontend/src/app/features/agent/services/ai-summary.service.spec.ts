import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TranslocoService } from '@jsverse/transloco';
import { errorHandlerInterceptor } from '../../../core/interceptors/error-handler.interceptor';
import { NotificationService } from '../../../core/services/notification.service';
import {
  AiConfigNotSetError,
  AiServiceUnavailableError,
  AiSummaryNotAllowedError,
  AiSummaryService,
} from './ai-summary.service';

describe('AiSummaryService', () => {
  let service: AiSummaryService;
  let ctrl: HttpTestingController;
  const notifications = { warning: vi.fn(), error: vi.fn(), info: vi.fn() };

  beforeEach(() => {
    vi.clearAllMocks();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([errorHandlerInterceptor])),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: notifications },
        { provide: TranslocoService, useValue: { translate: (k: string) => k } },
      ],
    });
    service = TestBed.inject(AiSummaryService);
    ctrl = TestBed.inject(HttpTestingController);
  });

  const failWith = (status: number): unknown => {
    let caught: unknown;
    service.generateSummary('c-1').subscribe({ error: (e) => (caught = e) });
    ctrl
      .expectOne((r) => r.url.endsWith('/contacts/c-1/ai-summary'))
      .flush({ message: 'server text' }, { status, statusText: 'err' });
    return caught;
  };

  it('maps 409 to AiSummaryNotAllowedError', () => {
    expect(failWith(409)).toBeInstanceOf(AiSummaryNotAllowedError);
  });

  it('keeps the existing 422 and 502 mappings', () => {
    expect(failWith(422)).toBeInstanceOf(AiConfigNotSetError);
    expect(failWith(502)).toBeInstanceOf(AiServiceUnavailableError);
  });

  it('shows no global toast for any failure (the panel owns the message)', () => {
    failWith(409);
    failWith(422);
    failWith(500);
    expect(notifications.warning).not.toHaveBeenCalled();
    expect(notifications.error).not.toHaveBeenCalled();
  });
});
