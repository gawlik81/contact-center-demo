import { InvalidResponseError, type HttpClient } from '@/services/api';

import { parseContactHistoryPage, parseCustomer, parseCustomerList } from './customer-parsing';
import type { ContactHistoryPage, Customer } from './customer-types';

/**
 * Customer calls of the agent (MOB-008), always through the signed-in client (`session.client`:
 * token, refresh on 401, the session's error handling). Personal data never goes into a path:
 * paths carry only UUIDs (they appear in error messages); the search phrase is a query parameter,
 * which the HTTP client keeps out of its errors.
 */

/**
 * Shortest phrase sent to `GET /api/customers?q=`. The backend has no minimum: one character
 * prefix-matches a large part of the tenant's customers (`ILIKE 'q%'` on first and last name), and
 * a blank `q` returns the plain paged list of ALL customers, so a blank phrase is never sent. Two
 * characters, as in the web agent desktop (`agent-customers-tab`, MIN_QUERY_LENGTH).
 */
export const MIN_SEARCH_LENGTH = 2;

/**
 * Longer phrases are cut (in code points): no name, e-mail or number is longer, and the URL stays
 * small.
 */
export const MAX_SEARCH_LENGTH = 100;

/**
 * Results of one search. With `q` the backend does not page: it returns at most `size` hits (max
 * {@link MAX_SEARCH_SIZE}, default 20), best first, as a single page (`page` 0, `last` true).
 */
export const SEARCH_LIMIT = 20;

/** The backend's cap on `size` of `GET /api/customers`. */
export const MAX_SEARCH_SIZE = 100;

/** Default page size of the contact history (backend default 20, max 100). */
export const HISTORY_PAGE_SIZE = 20;

const PHONE_LIKE = /^\+?[\d\s().-]+$/;

/** A UTF-16 surrogate standing alone (the `Array.from` code point of a broken pair). */
const isLoneSurrogate = (codePoint: string) =>
  codePoint.length === 1 && codePoint.charCodeAt(0) >= 0xd800 && codePoint.charCodeAt(0) <= 0xdfff;

/**
 * The phrase as sent: trimmed, inner whitespace collapsed, cut to {@link MAX_SEARCH_LENGTH} code
 * points (an emoji is never split) and without lone surrogates (`encodeURIComponent` throws on
 * them). A phrase that looks like a phone number loses its separators (`+48 000-000 000` →
 * `+48000000000`) and an international `00` prefix becomes `+` (`0048…` → `+48…`): the backend
 * matches phones only exactly, against the stored E.164 value. E-mails are sent as typed: the
 * backend stores them as entered and compares them case-sensitively.
 */
export function normalizeSearchQuery(input: string): string {
  const collapsed = Array.from(input)
    .filter((codePoint) => !isLoneSurrogate(codePoint))
    .join('')
    .trim()
    .replace(/\s+/g, ' ');
  const phrase = PHONE_LIKE.test(collapsed)
    ? collapsed.replace(/[\s().-]/g, '').replace(/^00/, '+')
    : collapsed;
  return Array.from(phrase).slice(0, MAX_SEARCH_LENGTH).join('').trim();
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Customer ids are UUIDs; anything else is answered 400 by the backend and never sent. */
export function isCustomerId(value: string): boolean {
  return UUID.test(value);
}

/**
 * `GET /api/customers?q=&size=`: fuzzy search (prefix of first / last name, word similarity of
 * the full name, exact phone or e-mail). `query` must be at least {@link MIN_SEARCH_LENGTH} long
 * after {@link normalizeSearchQuery}.
 */
export async function searchCustomers(
  client: HttpClient,
  query: string,
  options: { size?: number; signal?: AbortSignal } = {},
): Promise<Customer[]> {
  // Normalizing again is a no-op for a normalized phrase and keeps a raw one URL-safe.
  const q = normalizeSearchQuery(query);
  if (q.length < MIN_SEARCH_LENGTH) {
    throw new RangeError('searchCustomers: the phrase is too short');
  }
  const body = await client.get<unknown>('/api/customers', {
    query: { q, size: Math.min(options.size ?? SEARCH_LIMIT, MAX_SEARCH_SIZE) },
    signal: options.signal,
  });
  const customers = parseCustomerList(body);
  if (customers === null) throw new InvalidResponseError('GET', '/api/customers', 200);
  return customers;
}

/**
 * `GET /api/customers/{id}`: the agent's card (`AgentCustomerResponse`, BE-363). 404 when the
 * customer does not exist, belongs to another tenant or was anonymized.
 */
export async function getCustomer(
  client: HttpClient,
  customerId: string,
  signal?: AbortSignal,
): Promise<Customer> {
  const path = `/api/customers/${encodeURIComponent(customerId)}`;
  const customer = parseCustomer(await client.get<unknown>(path, { signal }));
  if (customer === null) throw new InvalidResponseError('GET', path, 200);
  return customer;
}

/**
 * `GET /api/contacts/customer/{customerId}?page=&size=`: the customer's contacts, newest first
 * (`started_at DESC`, offset paging). An unknown customer gives an empty page, not a 404.
 */
export async function getContactHistory(
  client: HttpClient,
  customerId: string,
  page: number,
  options: { size?: number; signal?: AbortSignal } = {},
): Promise<ContactHistoryPage> {
  const size = options.size ?? HISTORY_PAGE_SIZE;
  const path = `/api/contacts/customer/${encodeURIComponent(customerId)}`;
  const body = await client.get<unknown>(path, { query: { page, size }, signal: options.signal });
  const parsed = parseContactHistoryPage(body, size);
  if (parsed === null) throw new InvalidResponseError('GET', path, 200);
  return parsed;
}
