import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable } from 'rxjs';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';

@Injectable({ providedIn: 'root' })
export class OutboundCallService {
  private readonly http = inject(HttpClient);

  /** The caller maps every failure to one message itself, so the global toast is skipped. */
  call(phoneNumber: string, customerId: string): Observable<{ contactId: string; callId: string }> {
    return this.http.post<{ contactId: string; callId: string }>(
      '/api/telephony/calls/outbound',
      { phoneNumber, customerId },
      { context: new HttpContext().set(SKIP_ERROR_TOAST, true) },
    );
  }
}
