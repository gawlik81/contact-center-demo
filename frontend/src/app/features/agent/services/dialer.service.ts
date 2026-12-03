import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';
import { ManualCallResponse, ManualCampaignGroup } from '../../supervisor/models/campaign.model';

@Injectable({ providedIn: 'root' })
export class DialerService {
  private readonly http = inject(HttpClient);
  private readonly API = '/api/dialer';

  /**
   * The caller (manual campaign panel) maps every error status to exactly one message itself,
   * so the global error toast is skipped for this request only (FE-180).
   */
  manualCall(campaignId: string, recordId: string): Observable<ManualCallResponse> {
    return this.http.post<ManualCallResponse>(
      `${this.API}/manual/call`,
      { campaignId, recordId },
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  getManualCampaignRecords(): Observable<ManualCampaignGroup[]> {
    return this.http.get<ManualCampaignGroup[]>(`${this.API}/manual/records`);
  }
}
