import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';
import {
  SocialMessage,
  SocialMessagesPage,
  SendSocialMessageRequest,
} from '../models/social-message.model';

@Injectable({ providedIn: 'root' })
export class SocialContactService {
  private readonly http = inject(HttpClient);

  getMessages(
    contactId: string,
    page: number,
    size: number,
    silent = false,
  ): Observable<SocialMessagesPage> {
    const params = new HttpParams().set('page', page.toString()).set('size', size.toString());
    // `silent`: a background refresh (FE-152) must not raise the global error toast.
    const context = silent ? new HttpContext().set(SKIP_ERROR_TOAST, true) : undefined;
    return this.http.get<SocialMessagesPage>(`/api/contacts/${contactId}/social/messages`, {
      params,
      context,
    });
  }

  sendMessage(contactId: string, request: SendSocialMessageRequest): Observable<SocialMessage> {
    return this.http.post<SocialMessage>(`/api/contacts/${contactId}/social/message`, request);
  }
}
