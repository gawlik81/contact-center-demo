import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';
import { IvrService } from './ivr.service';

describe('IvrService', () => {
  it('getVoicebotMode() suppresses the error toast', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);

    TestBed.inject(IvrService).getVoicebotMode().subscribe();

    const req = http.expectOne((r) => r.url.endsWith('/ivr/voicebot-mode'));
    expect(req.request.method).toBe('GET');
    expect(req.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
    req.flush({ botMode: 'ASR_NLU' });
    http.verify();
  });
});
