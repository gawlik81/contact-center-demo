/** Test data of the after-contact work (MOB-009): only example numbers and names. */

export const CONTACT_ID = '5b3c2a10-0000-4000-8000-00000000a001';
export const OTHER_CONTACT_ID = '5b3c2a10-0000-4000-8000-00000000a002';

export const ACTIVE_CONTACTS = 'GET /api/agent/me/active-contacts';
export const dispositionsRoute = (id = CONTACT_ID) =>
  `GET /api/contacts/${id}/available-dispositions`;
export const dispositionRoute = (id = CONTACT_ID) => `PATCH /api/contacts/${id}/disposition`;
export const callbackRoute = (id = CONTACT_ID) => `POST /api/contacts/${id}/callback`;
export const STATUS_PATCH = 'PATCH /api/users/me/status';

/** An element of `GET /api/agent/me/active-contacts` (backend `ActiveContactResponse`). */
export function activeContact(overrides: Record<string, unknown> = {}) {
  return {
    contactId: CONTACT_ID,
    channel: 'PHONE',
    direction: 'INBOUND',
    status: 'COMPLETED',
    phase: 'WRAP_UP',
    assignedAt: '2026-12-25T09:00:00Z',
    startedAt: '2026-12-25T09:00:05Z',
    endedAt: '2026-12-25T09:06:00Z',
    wrapUpStartedAt: '2026-12-25T09:06:00Z',
    customerId: '6c4d3b20-0000-4000-8000-00000000c001',
    customerIdentifier: '+15550100',
    customerName: 'Jan Kowalski',
    queueId: '7d5e4c30-0000-4000-8000-00000000d001',
    queueName: 'Sprzedaż',
    subject: null,
    ...overrides,
  };
}

/** A contact the agent still handles (not ACW): never shown by MOB-009. */
export const ringingContact = (id: string) =>
  activeContact({ contactId: id, status: 'ASSIGNED', phase: 'RINGING', wrapUpStartedAt: null });

/** `available-dispositions` of a campaign with its own set (labels as the supervisor wrote). */
export const CAMPAIGN_CODES = [
  { dispositionCode: 'APPOINTMENT', label: 'Umówione spotkanie', tone: 'positive', ordinal: 1 },
  { dispositionCode: 'NOT_NOW', label: 'Nie teraz', tone: 'warning', ordinal: 2 },
  { dispositionCode: 'REFUSED', label: 'Odmowa', tone: 'negative', ordinal: 3 },
];

/** The answer of `POST /api/contacts/{id}/callback`. */
export function callbackBody(scheduledAt: string) {
  return {
    callbackId: '8e6f5d40-0000-4000-8000-00000000e001',
    phone: '+15550100',
    scheduledAt,
    status: 'PENDING',
    sourceType: 'INBOUND_CALLBACK',
    originContactId: CONTACT_ID,
  };
}

/** 409 of the backend for notes on an anonymised contact (BE-374). */
export const ANONYMIZED = {
  type: 'https://contactcenter.io/errors/invalid-operation',
  title: 'Niedozwolona operacja',
  error: 'CONTACT_ANONYMIZED',
};

/** 409 of the backend for an active or foreign contact (no `error` code). */
export const INVALID_OPERATION = {
  type: 'https://contactcenter.io/errors/invalid-operation',
  title: 'Niedozwolona operacja',
};

/** 422 when `scheduledAt` is not in the future. */
export const CALLBACK_IN_PAST = {
  type: 'https://contactcenter.io/errors/validation-failed',
  errors: { scheduledAt: 'musi być datą w przyszłości' },
};

export const relatedRoute = (id = CONTACT_ID) => `GET /api/contacts/${id}/related`;

/** A callback of `GET /api/contacts/{id}/related` scheduled from the contact (`RelatedItem`). */
export function relatedCallback(scheduledAt: string, callbackStatus = 'PENDING') {
  return {
    itemType: 'CALLBACK',
    relationType: 'CHILD',
    contactId: null,
    startedAt: null,
    channel: null,
    direction: null,
    status: null,
    remoteAddress: null,
    callbackId: '8e6f5d40-0000-4000-8000-00000000e001',
    scheduledAt,
    callbackStatus,
    phone: '+15550100',
    firstName: null,
    lastName: null,
  };
}
