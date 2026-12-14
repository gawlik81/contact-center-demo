import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { describe, expect, it, afterEach } from 'vitest';
import { ReportsService } from './reports.service';
import { REPORT_CHANNEL_OPTIONS } from '../../../core/models/report-channel.model';

describe('ReportsService channel param', () => {
  afterEach(() => TestBed.inject(HttpTestingController).verify());

  it.each(REPORT_CHANNEL_OPTIONS.map((o) => o.value))('sends channel=%s unchanged', (channel) => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const svc = TestBed.inject(ReportsService);
    svc
      .getAgentReport({ dateFrom: '2026-01-01', dateTo: '2026-01-31', channel }, 0, 20)
      .subscribe();
    const req = TestBed.inject(HttpTestingController).expectOne((r) =>
      r.url.endsWith('/reports/agents'),
    );
    expect(req.request.params.get('channel')).toBe(channel);
    expect(['CALL', 'CHAT']).not.toContain(req.request.params.get('channel'));
    req.flush({ content: [], totalElements: 0, totalPages: 0, page: 0, size: 20 });
  });
});
