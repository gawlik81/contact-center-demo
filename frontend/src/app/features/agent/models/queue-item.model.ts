import { ServerInstant } from '../../../core/utils/server-instant';
import { ContactType } from './contact-tab.model';

export interface QueueItem {
  id: string;
  type: ContactType;
  customerName: string;
  customerIdentifier: string; // phone number or email
  /** null when the server value was missing or unparseable (shown as a dash, never as 0:00). */
  waitingSince: Date | null;
  queueName: string;
  priority: number;
}

/** A queue item as it arrives over WS: `waitingSince` is an ISO string (numeric epoch seconds still tolerated). */
export interface QueueItemWire extends Omit<QueueItem, 'waitingSince'> {
  waitingSince?: ServerInstant | null;
}
