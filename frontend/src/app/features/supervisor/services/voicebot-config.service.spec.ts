import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse, HttpHeaders, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';
import {
  VoicebotConfigRequest,
  VoicebotConfigService,
  classifyVoicebotError,
} from './voicebot-config.service';

const URL = '/api/supervisor/voicebot-config';

describe('VoicebotConfigService', () => {
  let service: VoicebotConfigService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(VoicebotConfigService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('GET skips the global error toast', () => {
    service.getConfig().subscribe();
    const req = http.expectOne(URL);
    expect(req.request.method).toBe('GET');
    expect(req.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
    req.flush({});
  });

  it('PUT sends the request body unchanged, keeping null and 0 distinct', () => {
    const body: VoicebotConfigRequest = {
      enabled: false,
      region: 'US',
      agentId: null,
      apiKey: null,
      maxConcurrentCalls: 0,
      unlimited: false,
      version: 0,
    };
    service.saveConfig(body).subscribe();
    const req = http.expectOne(URL);
    expect(req.request.method).toBe('PUT');
    expect(req.request.body.maxConcurrentCalls).toBe(0);
    expect(req.request.body.version).toBe(0);
    req.flush({});
  });

  it('DELETE carries ?version= also when the version is 0', () => {
    service.deleteConfig(0).subscribe();
    const req = http.expectOne((r) => r.url === URL);
    expect(req.request.method).toBe('DELETE');
    expect(req.request.params.get('version')).toBe('0');
    req.flush(null);
  });

  it('rotate posts the version in the body', () => {
    service.rotateToolSecret(3).subscribe();
    const req = http.expectOne(`${URL}/tool-secret/rotate`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ version: 3 });
    req.flush({});
  });

  it('end previous window uses DELETE /tool-secret/previous?version=', () => {
    service.endPreviousToolSecret(4).subscribe();
    const req = http.expectOne((r) => r.url === `${URL}/tool-secret/previous`);
    expect(req.request.method).toBe('DELETE');
    expect(req.request.params.get('version')).toBe('4');
    req.flush({});
  });

  it('webhook secret PUT and DELETE carry the version', () => {
    service.setWebhookSecret('whsec', 5).subscribe();
    const put = http.expectOne(`${URL}/webhook-secret`);
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual({ secret: 'whsec', version: 5 });
    put.flush({});

    service.clearWebhookSecret(6).subscribe();
    const del = http.expectOne((r) => r.url === `${URL}/webhook-secret`);
    expect(del.request.method).toBe('DELETE');
    expect(del.request.params.get('version')).toBe('6');
    del.flush({});
  });
});

describe('classifyVoicebotError', () => {
  const err = (status: number, body?: unknown, headers?: Record<string, string>) =>
    new HttpErrorResponse({ status, error: body, headers: new HttpHeaders(headers) });

  it('maps the 409 codes', () => {
    expect(classifyVoicebotError(err(409, { code: 'VERSION_CONFLICT' })).kind).toBe(
      'VERSION_CONFLICT',
    );
    expect(classifyVoicebotError(err(409, { code: 'AI_AGENTS_NOT_ALLOWED' })).kind).toBe(
      'AI_AGENTS_NOT_ALLOWED',
    );
    expect(classifyVoicebotError(err(409, { code: 'CONFIGURATION_INCOMPLETE' })).kind).toBe(
      'CONFIGURATION_INCOMPLETE',
    );
  });

  it('maps 400 to a field map, 403 and network errors', () => {
    const v = classifyVoicebotError(err(400, { errors: { agentId: 'x' } }));
    expect(v.kind).toBe('VALIDATION');
    expect(v.fieldErrors).toEqual({ agentId: 'x' });
    expect(classifyVoicebotError(err(403)).kind).toBe('FORBIDDEN');
    expect(classifyVoicebotError(err(0)).kind).toBe('NETWORK');
    expect(classifyVoicebotError(err(500)).kind).toBe('GENERIC');
  });

  it('reads retryAfterSeconds from the body, falling back to Retry-After', () => {
    expect(
      classifyVoicebotError(err(429, { retryAfterSeconds: 120 }, { 'Retry-After': '30' })),
    ).toMatchObject({ kind: 'RATE_LIMITED', retryAfterSeconds: 120 });
    expect(classifyVoicebotError(err(429, {}, { 'Retry-After': '45' })).retryAfterSeconds).toBe(45);
    expect(classifyVoicebotError(err(429, {})).retryAfterSeconds).toBeNull();
  });
});
