// Copied from frontend/src/app/core/models/customer-profile.model.ts and
// features/agent/models/customer-search.model.ts. Personal data: never log or persist.

export interface CustomerProfile {
  id: string;
  firstName: string;
  lastName: string;
  externalId?: string;
  phones: string[];
  emails: string[];
  recentContacts: ContactHistoryItem[];
}

export interface ContactHistoryItem {
  id: string;
  /** Sub-channels (SOCIAL_*) come from the API as stored; the family is SOCIAL. */
  channel:
    'PHONE' | 'EMAIL' | 'SOCIAL' | 'SOCIAL_FACEBOOK' | 'SOCIAL_INSTAGRAM' | 'SOCIAL_WHATSAPP';
  date: string; // ISO 8601
  disposition: string;
  agentName?: string;
  notes?: string | null;
}

/** Lightweight customer summary returned by `GET /api/customers?search=...&limit=20`. */
export interface CustomerSummary {
  customerId: string;
  firstName?: string;
  lastName?: string;
  externalId?: string;
  phone: string[];
  email: string[];
  /** ISO 8601 timestamp of the most recent contact; absent if the customer has no contacts yet. */
  lastContactAt?: string;
}

export interface CustomerSearchResponse {
  content: CustomerSummary[];
  totalElements: number;
}
