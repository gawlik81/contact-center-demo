import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpErrorResponse } from '@angular/common/http';
import { Observable, throwError } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { SKIP_ERROR_TOAST } from '../../../core/interceptors/error-handler.interceptor';
import { environment } from '../../../../environments/environment';

export interface AiSummaryResponse {
  summary: string;
  modelUsed: string;
  tokensUsed: number;
}

export class AiConfigNotSetError extends Error {
  constructor() {
    super('AI provider is not configured for this tenant.');
    this.name = 'AiConfigNotSetError';
  }
}

export class AiServiceUnavailableError extends Error {
  constructor() {
    super('AI service is temporarily unavailable.');
    this.name = 'AiServiceUnavailableError';
  }
}

/** The contact belongs to another agent (HTTP 409): retrying cannot help. */
export class AiSummaryNotAllowedError extends Error {
  constructor() {
    super('Only the agent handling this contact can generate its AI summary.');
    this.name = 'AiSummaryNotAllowedError';
  }
}

@Injectable({ providedIn: 'root' })
export class AiSummaryService {
  private readonly http = inject(HttpClient);

  generateSummary(contactId: string): Observable<AiSummaryResponse> {
    return this.http
      .post<AiSummaryResponse>(`${environment.apiUrl}/contacts/${contactId}/ai-summary`, null, {
        // The panel shows its own message for every failure; no second toast.
        context: new HttpContext().set(SKIP_ERROR_TOAST, true),
      })
      .pipe(
        catchError((err: HttpErrorResponse) => {
          if (err.status === 422) return throwError(() => new AiConfigNotSetError());
          if (err.status === 409) return throwError(() => new AiSummaryNotAllowedError());
          if (err.status === 502) return throwError(() => new AiServiceUnavailableError());
          return throwError(() => err);
        }),
      );
  }
}
