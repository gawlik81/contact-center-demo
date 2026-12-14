import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../../environments/environment';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';
import {
  ContactEventResponse,
  ContactResponse,
  ContactTranscription,
  EmailPreviewResponse,
  HandoverDataResponse,
  RecordingUrlResponse,
  RelatedItem,
  SetDispositionRequest,
} from '../../../core/models/contact.model';
import { ReportChannel } from '../../../core/models/report-channel.model';
import { PagedResponse } from '../../../core/models/paged-response.model';

export type {
  ContactEventResponse,
  ContactResponse,
  EmailPreviewResponse,
  RecordingUrlResponse,
  RelatedItem,
  SetDispositionRequest,
};

export interface ContactFilterParams {
  dateFrom?: string;
  dateTo?: string;
  channel?: ReportChannel;
  status?: string;
  queueId?: string;
  campaignId?: string;
  remoteAddress?: string;
  durationMin?: number;
  durationMax?: number;
}

@Injectable({ providedIn: 'root' })
export class ContactService {
  private readonly http = inject(HttpClient);

  getContact(contactId: string, options?: { silent?: boolean }): Observable<ContactResponse> {
    return this.http.get<ContactResponse>(
      `${environment.apiUrl}/contacts/${contactId}`,
      options?.silent ? { context: new HttpContext().set(SKIP_ERROR_TOAST, true) } : undefined,
    );
  }

  setDisposition(
    contactId: string,
    dispositionCode: string,
    notes: string,
  ): Observable<ContactResponse> {
    const body: SetDispositionRequest = { dispositionCode, notes };
    // DispositionSaveService shows the single, specific error toast itself.
    return this.http.patch<ContactResponse>(
      `${environment.apiUrl}/contacts/${contactId}/disposition`,
      body,
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  getRecordingUrl(contactId: string): Observable<RecordingUrlResponse> {
    return this.http.get<RecordingUrlResponse>(
      `${environment.apiUrl}/contacts/${contactId}/recording`,
    );
  }

  /** Errors are shown inside the transcript section, so the global toast is suppressed. */
  getTranscriptions(contactId: string): Observable<ContactTranscription[]> {
    return this.http.get<ContactTranscription[]>(
      `${environment.apiUrl}/contacts/${contactId}/transcriptions`,
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  getEmailPreview(contactId: string): Observable<EmailPreviewResponse> {
    return this.http.get<EmailPreviewResponse>(
      `${environment.apiUrl}/contacts/${contactId}/email-preview`,
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  getEmailMessageEmlUrl(contactId: string, messageId: string): Observable<RecordingUrlResponse> {
    return this.http.get<RecordingUrlResponse>(
      `${environment.apiUrl}/contacts/${contactId}/email-messages/${messageId}/eml`,
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  /** Null on 204 (nothing stored). The panel presents errors itself, so no global toast. */
  getHandoverData(contactId: string): Observable<HandoverDataResponse | null> {
    return this.http.get<HandoverDataResponse | null>(
      `${environment.apiUrl}/contacts/${contactId}/handover-data`,
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  getRelatedContacts(contactId: string): Observable<RelatedItem[]> {
    return this.http.get<RelatedItem[]>(`${environment.apiUrl}/contacts/${contactId}/related`);
  }

  getContactEvents(
    contactId: string,
    options?: { silent?: boolean },
  ): Observable<ContactEventResponse[]> {
    return this.http.get<ContactEventResponse[]>(
      `${environment.apiUrl}/contacts/${contactId}/events`,
      options?.silent ? { context: new HttpContext().set(SKIP_ERROR_TOAST, true) } : undefined,
    );
  }

  /**
   * Confirms that the agent has opened/accepted an EMAIL or SOCIAL contact.
   * Transitions the contact from ASSIGNED → ACTIVE on the backend, which stops
   * ContactAssignmentMonitor from re-queuing it.
   */
  acceptContact(contactId: string, options?: { silent?: boolean }): Observable<ContactResponse> {
    return this.http.post<ContactResponse>(
      `${environment.apiUrl}/contacts/${contactId}/accept`,
      {},
      options?.silent ? { context: new HttpContext().set(SKIP_ERROR_TOAST, true) } : undefined,
    );
  }

  /**
   * Abandons an EMAIL or SOCIAL contact without sending a reply.
   * Transitions the contact to ABANDONED on the backend.
   */
  abandonContact(contactId: string, options?: { silent?: boolean }): Observable<ContactResponse> {
    return this.http.post<ContactResponse>(
      `${environment.apiUrl}/contacts/${contactId}/abandon`,
      {},
      options?.silent ? { context: new HttpContext().set(SKIP_ERROR_TOAST, true) } : undefined,
    );
  }

  /**
   * Returns an EMAIL/SOCIAL contact to the queue (agent cleared) so someone else can take
   * it. Idempotent when it is already queued; 404 = unknown contact, 409 = it is not (or no
   * longer) this agent's, or it is not releasable (PHONE, terminal state).
   * The caller shows its own, status-specific message, so the global error toast is skipped.
   */
  releaseContact(contactId: string): Observable<ContactResponse> {
    return this.http.post<ContactResponse>(
      `${environment.apiUrl}/contacts/${contactId}/release`,
      {},
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }

  getContacts(
    filters: ContactFilterParams,
    page: number,
    size: number,
  ): Observable<PagedResponse<ContactResponse>> {
    let params = new HttpParams().set('page', page.toString()).set('size', size.toString());

    if (filters.dateFrom) params = params.set('dateFrom', filters.dateFrom);
    if (filters.dateTo) params = params.set('dateTo', filters.dateTo);
    if (filters.channel) params = params.set('channel', filters.channel);
    if (filters.status) params = params.set('status', filters.status);
    if (filters.queueId) params = params.set('queueId', filters.queueId);
    if (filters.campaignId) params = params.set('campaignId', filters.campaignId);
    if (filters.remoteAddress) params = params.set('remoteAddress', filters.remoteAddress);
    if (filters.durationMin !== undefined)
      params = params.set('durationMin', filters.durationMin.toString());
    if (filters.durationMax !== undefined)
      params = params.set('durationMax', filters.durationMax.toString());

    return this.http.get<PagedResponse<ContactResponse>>(`${environment.apiUrl}/contacts`, {
      params,
    });
  }
}
