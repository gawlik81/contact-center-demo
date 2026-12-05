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
    | 'PHONE'
    | 'EMAIL'
    | 'SOCIAL'
    | 'SOCIAL_FACEBOOK'
    | 'SOCIAL_INSTAGRAM'
    | 'SOCIAL_WHATSAPP';
  date: string; // ISO 8601
  disposition: string;
  agentName?: string;
  notes?: string | null;
}
