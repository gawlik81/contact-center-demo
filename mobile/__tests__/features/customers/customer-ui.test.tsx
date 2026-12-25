import { act, fireEvent, render, screen } from '@testing-library/react-native';
import * as ReactNative from 'react-native';
import { StyleSheet } from 'react-native';

import { ContactHistoryItem } from '@/features/customers/ContactHistoryItem';
import { CustomerRow } from '@/features/customers/CustomerRow';
import {
  displayNameOf,
  durationParts,
  formatServerDateTime,
} from '@/features/customers/customer-format';
import { parseContactHistoryEntry, parseCustomer, type Customer } from '@/services/customers';
import i18n from '@/shared/i18n';
import { themes } from '@/shared/ui';

import { CUSTOMER_ID, contactBody, customerBody } from '../../support/customers';

const customer = (overrides: Record<string, unknown> = {}): Customer =>
  parseCustomer(customerBody(overrides))!;

beforeEach(async () => {
  await act(() => i18n.changeLanguage('pl'));
});

afterEach(() => {
  jest.restoreAllMocks();
});

describe('displayNameOf', () => {
  it('falls back from the name to the external id, phone and e-mail', () => {
    expect(displayNameOf(customer())).toBe('Jan Kowalski');
    expect(displayNameOf(customer({ firstName: undefined }))).toBe('Kowalski');
    const noName = { firstName: undefined, lastName: undefined };
    expect(displayNameOf(customer(noName))).toBe('EXT-0001');
    expect(displayNameOf(customer({ ...noName, externalId: undefined }))).toBe('+48000000000');
    expect(displayNameOf(customer({ ...noName, externalId: undefined, phone: [] }))).toBe(
      'jan.kowalski@example.test',
    );
    expect(
      displayNameOf(customer({ ...noName, externalId: undefined, phone: [], email: [] })),
    ).toBeNull();
  });
});

describe('formatServerDateTime', () => {
  // Instants built from local wall-clock times, so the expected day holds in every time zone.
  const local = (year: number, month: number, day: number) =>
    new Date(year, month - 1, day, 10, 15, 32);
  const now = new Date(2026, 11, 25, 12).getTime();

  it('formats in the app language, with the year only when it is not the current one', () => {
    // Nanoseconds as the backend sends them (Instant with 9 fraction digits).
    const nanos = local(2026, 11, 4).toISOString().replace('.000Z', '.999999999Z');
    const sameYear = formatServerDateTime(nanos, 'pl', now)!;
    expect(sameYear).toMatch(/4 lis/);
    expect(sameYear).toMatch(/10:15/);
    expect(sameYear).not.toMatch(/2026/);
    expect(formatServerDateTime(local(2025, 11, 4).toISOString(), 'en', now)).toMatch(/Nov.*2025/);
    // Legacy epoch seconds are understood as well.
    expect(formatServerDateTime(local(2026, 11, 4).getTime() / 1000 + 0.5, 'de', now)).toMatch(
      /4\. Nov/,
    );
  });

  it('returns null for a value that is not an instant', () => {
    expect(formatServerDateTime(null, 'pl', now)).toBeNull();
    expect(formatServerDateTime('2026', 'pl', now)).toBeNull();
  });

  it('splits a duration', () => {
    expect(durationParts(300)).toEqual({ minutes: 5, seconds: 0 });
    expect(durationParts(3725.4)).toEqual({ minutes: 62, seconds: 5 });
    expect(durationParts(-3)).toEqual({ minutes: 0, seconds: 0 });
  });
});

describe('CustomerRow', () => {
  it('is one button for TalkBack and opens the customer', async () => {
    const onOpen = jest.fn();
    await render(<CustomerRow customer={customer()} onOpen={onOpen} />);

    const row = screen.getByRole('button', { name: /^Jan Kowalski, / });
    expect(row).toHaveAccessibleName(
      /\+48000000000 · jan\.kowalski@example\.test, Ostatni kontakt: /,
    );
    await fireEvent.press(row);
    expect(onOpen).toHaveBeenCalledWith(expect.objectContaining({ customerId: CUSTOMER_ID }));
  });

  it('uses the dark tokens in dark mode', async () => {
    jest.spyOn(ReactNative, 'useColorScheme').mockReturnValue('dark');
    await render(<CustomerRow customer={customer()} onOpen={() => undefined} />);

    expect(StyleSheet.flatten(screen.getByText('Jan Kowalski').props.style).color).toBe(
      themes.dark.textStrong,
    );
  });
});

describe('ContactHistoryItem', () => {
  it('shows an unknown status and channel without crashing', async () => {
    const entry = parseContactHistoryEntry(
      contactBody({ channel: 'VIDEO', status: 'ESCALATED', durationSeconds: undefined }),
    )!;
    await render(<ContactHistoryItem entry={entry} />);

    expect(screen.getByText('Inny status')).toBeOnTheScreen();
    expect(screen.getByText('Inny kanał · Przychodzący')).toBeOnTheScreen();
  });

  it('marks an open call as ongoing and names a missing disposition', async () => {
    const entry = parseContactHistoryEntry(
      contactBody({
        status: 'ACTIVE',
        endedAt: undefined,
        durationSeconds: undefined,
        dispositionCode: undefined,
        agentName: undefined,
      }),
    )!;
    await render(<ContactHistoryItem entry={entry} />);

    expect(screen.getByText('Trwa')).toBeOnTheScreen();
    expect(screen.getByText('Telefon · Przychodzący · W toku')).toBeOnTheScreen();
    expect(screen.getByText('Bez dyspozycji')).toBeOnTheScreen();
    expect(screen.queryByText(/^Agent:/)).toBeNull();
  });
});
