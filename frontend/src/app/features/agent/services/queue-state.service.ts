import { Injectable, inject, signal } from '@angular/core';
import { filter } from 'rxjs';
import { WebSocketService } from '../../../core/services/websocket.service';
import { toServerDate } from '../../../core/utils/server-instant';
import { QueueItem } from '../models/queue-item.model';
import { WsEvent, QueueUpdatePayload } from '../models/ws-event.model';

@Injectable({ providedIn: 'root' })
export class QueueStateService {
  private readonly ws = inject(WebSocketService);

  readonly queueItems = signal<QueueItem[]>([]);

  constructor() {
    this.ws.events$.pipe(filter((e: WsEvent) => e.eventType === 'QUEUE_UPDATE')).subscribe((e) => {
      const payload = e.payload as QueueUpdatePayload;
      // waitingSince arrives as epoch seconds over WS (or ISO later): normalise it once to a Date.
      // An unusable value stays null (no invented time) and is reported once per batch.
      const raw = payload.items ?? [];
      const items = raw.map((item) => ({ ...item, waitingSince: toServerDate(item.waitingSince) }));
      const badCount = items.filter((i) => i.waitingSince === null).length;
      if (badCount > 0) {
        const sample = raw[items.findIndex((i) => i.waitingSince === null)].waitingSince;
        console.warn(
          `QUEUE_UPDATE: ${badCount}/${items.length} items without a usable waitingSince`,
          typeof sample === 'string' ? sample.slice(0, 40) : sample,
        );
      }
      this.queueItems.set(items);
    });
  }

  /** Root singleton: called on logout so the next login never sees the previous tenant's queue. */
  reset(): void {
    this.queueItems.set([]);
  }
}
