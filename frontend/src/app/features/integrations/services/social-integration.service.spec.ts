import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SocialIntegrationService } from './social-integration.service';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';

describe('SocialIntegrationService - webhook secrets (BE-299)', () => {
  let service: SocialIntegrationService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(SocialIntegrationService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('PUTs null for unchanged fields and "" for cleared ones', () => {
    service.updateWebhookSecrets('int-1', { appSecret: null, verifyToken: '' }).subscribe();

    const req = http.expectOne('/api/integrations/int-1/webhook-secrets');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toStrictEqual({ appSecret: null, verifyToken: '' });
    expect(req.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
    req.flush({});
  });

  it('PUTs the new values verbatim', () => {
    service.updateWebhookSecrets('int-1', { appSecret: 's3cret', verifyToken: 'tok' }).subscribe();

    const req = http.expectOne('/api/integrations/int-1/webhook-secrets');
    expect(req.request.body).toStrictEqual({ appSecret: 's3cret', verifyToken: 'tok' });
    req.flush({});
  });

  it('sends optional appSecret / verifyToken with the WhatsApp connect request', () => {
    service
      .connectWhatsApp({
        phoneNumberId: '1',
        accessToken: 't',
        displayName: 'n',
        appSecret: 'sec',
        verifyToken: 'vt',
      })
      .subscribe();

    const req = http.expectOne('/api/integrations/WHATSAPP/connect');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toMatchObject({ appSecret: 'sec', verifyToken: 'vt' });
    expect(req.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
    req.flush({});
  });
});
