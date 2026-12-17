import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { WebSocketService } from '../../../core/services/websocket.service';
import { GOLDEN, GOLDEN_MS } from '../../../core/utils/ws-golden-fixtures';
import { WsEvent } from '../models/ws-event.model';
import { QueueStateService } from './queue-state.service';

describe('QueueStateService (FE-187)', () => {
  let events$: Subject<WsEvent>;
  let service: QueueStateService;

  beforeEach(() => {
    events$ = new Subject<WsEvent>();
    TestBed.configureTestingModule({
      providers: [{ provide: WebSocketService, useValue: { events$ } }],
    });
    service = TestBed.inject(QueueStateService);
  });

  const item = (id: string, waitingSince: unknown) => ({
    id,
    type: 'PHONE',
    customerName: 'Jan Kowalski',
    customerIdentifier: '+48500000000',
    waitingSince,
    queueName: 'Support PL',
    priority: 1,
  });

  afterEach(() => vi.restoreAllMocks());

  it('turns waitingSince (golden epoch seconds, ISO) into a Date and does not warn', () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    events$.next({
      eventType: 'QUEUE_UPDATE',
      payload: {
        items: [item('a', GOLDEN.waitingSince), item('b', '2026-11-04T10:14:00.250Z')],
      },
    });
    const [a, b] = service.queueItems();
    expect(a.waitingSince?.getTime()).toBe(GOLDEN_MS.waitingSince);
    expect(b.waitingSince?.getTime()).toBe(GOLDEN_MS.waitingSince);
    expect(warn).not.toHaveBeenCalled();
  });

  it('keeps null (no invented time) and warns ONCE per batch for unusable waitingSince', () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    events$.next({
      eventType: 'QUEUE_UPDATE',
      payload: {
        items: [
          item('a', GOLDEN.waitingSince),
          item('b', 'garbage'),
          item('c', null),
          item('d', '1793787330'),
        ],
      },
    });
    expect(service.queueItems().map((i) => i.waitingSince === null)).toEqual([
      false,
      true,
      true,
      true,
    ]);
    expect(warn).toHaveBeenCalledTimes(1);
    expect(warn.mock.calls[0][0]).toContain('3/4');
    expect(warn.mock.calls[0][1]).toBe('garbage');
  });

  it('an empty or missing items list clears the queue', () => {
    events$.next({ eventType: 'QUEUE_UPDATE', payload: { items: [item('a', 1793787240.25)] } });
    events$.next({ eventType: 'QUEUE_UPDATE', payload: {} });
    expect(service.queueItems()).toEqual([]);
  });

  it('reset() empties the list, so the next login does not see this queue', () => {
    events$.next({
      eventType: 'QUEUE_UPDATE',
      payload: { items: [item('a', GOLDEN.waitingSince)] },
    });
    service.reset();
    expect(service.queueItems()).toEqual([]);
  });
});
