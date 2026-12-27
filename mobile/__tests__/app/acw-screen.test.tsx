import { act, fireEvent, screen, within } from '@testing-library/react-native';
import { DateTimePickerAndroid } from '@react-native-community/datetimepicker';
import { router } from 'expo-router';
import { renderRouter } from 'expo-router/testing-library';

import { acw } from '@/features/disposition/use-acw';
import { REFRESH_TOKEN_KEY } from '@/services/auth';
import i18n from '@/shared/i18n';

import {
  ACTIVE_CONTACTS,
  ANONYMIZED,
  CAMPAIGN_CODES,
  CONTACT_ID,
  OTHER_CONTACT_ID,
  STATUS_PATCH,
  activeContact,
  callbackBody,
  callbackRoute,
  dispositionRoute,
  dispositionsRoute,
  relatedCallback,
  relatedRoute,
} from '../support/acw';
import { resetAppSession } from '../support/app-session';
import { FakeServer, networkDown, noContent, ok, problem } from '../support/fake-server';
import { ME } from '../support/live';
import { secureStoreValues } from '../support/secure-store';
import { findSignedInHome, openTab, tabButton } from '../support/tabs';
import { accessToken, refreshToken } from '../support/tokens';
import { WARM_UP_TIMEOUT_MS, warmUpScreenModules } from '../support/warm-up';

jest.mock('@/services/auth/session', () =>
  // eslint-disable-next-line @typescript-eslint/no-require-imports -- jest.mock factories cannot import.
  require('../support/app-session').sessionModuleWithFreshSessions(),
);

const APP_DIR = 'src/app';
const CONFIG = { android: { minVersion: '0.0.0', recommendedVersion: '0.0.0' } };
const openPicker = DateTimePickerAndroid.open as jest.Mock;

let server: FakeServer;
/** What `active-contacts` answers right now. */
let listed: unknown[];
/** `active-contacts` fails (no network) while true. */
let listFails: boolean;
/** The agent's status as `GET /api/users/me` answers it. */
let meStatus: string;

beforeAll(warmUpScreenModules, WARM_UP_TIMEOUT_MS);

beforeEach(async () => {
  server = new FakeServer();
  globalThis.fetch = server.fetch;
  secureStoreValues().clear();
  acw.clear();
  resetAppSession();
  openPicker.mockReset();
  await act(() => i18n.changeLanguage('pl'));
  // The app was killed during ACW: it starts again with the stored session.
  secureStoreValues().set(REFRESH_TOKEN_KEY, 'stored-refresh');
  listed = [activeContact()];
  listFails = false;
  meStatus = 'AFTER_CONTACT';
  server
    .on('POST /api/auth/refresh', ok({ accessToken: accessToken(), refreshToken: refreshToken() }))
    .on('GET /api/users/me', () => ok({ ...ME, status: meStatus })())
    .on('GET /api/public/mobile/config', ok(CONFIG))
    .on('POST /api/auth/logout', noContent())
    .on(ACTIVE_CONTACTS, () => (listFails ? networkDown()() : ok(listed)()))
    .on(dispositionsRoute(), ok(CAMPAIGN_CODES))
    .on(relatedRoute(), ok([]))
    .on(STATUS_PATCH, ok({ ...ME, status: 'BREAK', statusSince: '2026-12-25T09:12:00Z' }));
});

const settle = () => act(() => jest.advanceTimersByTimeAsync(0));

/** Cold start with a pending ACW: the Status tab shows it; the form is opened from there. */
async function startAndOpenForm() {
  await renderRouter(APP_DIR, { initialUrl: '/' });
  await findSignedInHome();
  await fireEvent.press(await screen.findByTestId(`acw-open-${CONTACT_ID}`));
  await screen.findByTestId(`acw-codes-APPOINTMENT`);
}

describe('after-contact work (MOB-009)', () => {
  it('after a restart the pending ACW is on the Status tab, with a count on the tab', async () => {
    await renderRouter(APP_DIR, { initialUrl: '/' });
    await findSignedInHome();

    const card = await screen.findByTestId(`acw-pending-${CONTACT_ID}`);
    expect(within(card).getByText('Wynik kontaktu do zapisania')).toBeOnTheScreen();
    expect(within(card).getByText('Jan Kowalski')).toBeOnTheScreen();
    expect(tabButton('status')).toHaveAccessibleName('Status, 1 wynik kontaktu do zapisania');
    expect(server.calls(ACTIVE_CONTACTS)).not.toHaveLength(0);
  });

  it('shows the contact’s own codes, saves code and note, then sets Break with a way to Status', async () => {
    await startAndOpenForm();

    expect(
      within(screen.getByTestId('acw-codes'))
        .getAllByRole('radio')
        .map((radio) => radio.props.accessibilityLabel),
    ).toEqual(['Umówione spotkanie', 'Nie teraz', 'Odmowa']);
    expect(
      screen.getByText(
        'Po zapisie ustawimy Ci status Przerwa, bo rozmowy nie trafiają teraz na ten telefon.',
      ),
    ).toBeOnTheScreen();

    await fireEvent.press(screen.getByRole('radio', { name: 'Nie teraz' }));
    expect(screen.getByRole('radio', { name: 'Nie teraz' })).toBeChecked();
    await fireEvent.changeText(screen.getByTestId('acw-notes'), 'Prosi o kontakt w styczniu');
    server.on(dispositionRoute(), ok({}));
    listed = [];
    await fireEvent.press(screen.getByTestId('acw-save'));
    await settle();

    expect(server.json(server.calls(dispositionRoute())[0]!)).toEqual({
      dispositionCode: 'NOT_NOW',
      notes: 'Prosi o kontakt w styczniu',
    });
    expect(server.json(server.calls(STATUS_PATCH)[0]!)).toEqual({ status: 'BREAK' });
    expect(await screen.findByText('Wynik zapisany')).toBeOnTheScreen();
    // S4: nothing about switching to Available before MOB-010.
    expect(
      screen.getByText('Twój status to Przerwa. Zmienisz go na zakładce Status.'),
    ).toBeOnTheScreen();

    await fireEvent.press(screen.getByTestId('acw-go-to-status'));
    await findSignedInHome();
    expect(screen.getByRole('radio', { name: 'Przerwa' })).toBeChecked();
    expect(screen.queryByTestId('acw-pending')).toBeNull();
  });

  it('not in After contact (e.g. Offline after a restart): the form says so, the save keeps it', async () => {
    meStatus = 'OFFLINE';
    await startAndOpenForm();
    expect(screen.getByTestId('acw-status-note')).toHaveTextContent(
      'Po zapisie status zostanie bez zmian (Offline).',
    );
    await fireEvent.press(screen.getByRole('radio', { name: 'Nie teraz' }));
    server.on(dispositionRoute(), ok({}));
    listed = [];
    await fireEvent.press(screen.getByTestId('acw-save'));
    await settle();

    expect(
      await screen.findByText('Status bez zmian: Offline. Zmienisz go na zakładce Status.'),
    ).toBeOnTheScreen();
    expect(server.calls(STATUS_PATCH)).toHaveLength(0);
  });

  it('a failed first read shows on the Status tab with a retry (S3)', async () => {
    listFails = true;
    await renderRouter(APP_DIR, { initialUrl: '/' });
    await findSignedInHome();
    expect(await screen.findByTestId('acw-load-failed')).toHaveTextContent(
      /^Nie udało się sprawdzić, czy masz wyniki kontaktów do zapisania\./,
    );

    listFails = false;
    await fireEvent.press(screen.getByTestId('acw-load-retry'));
    await settle();
    expect(await screen.findByTestId(`acw-pending-${CONTACT_ID}`)).toBeOnTheScreen();
    expect(screen.queryByTestId('acw-load-failed')).toBeNull();
  });

  it('the form opened while the list could not be read: an error with a retry, no endless spinner', async () => {
    listFails = true;
    await renderRouter(APP_DIR, { initialUrl: '/' });
    await findSignedInHome();
    await screen.findByTestId('acw-load-failed');
    await act(() => router.push(`/acw/${CONTACT_ID}`));

    expect(await screen.findByText('Nie udało się wczytać kontaktu')).toBeOnTheScreen();
    listFails = false;
    await fireEvent.press(screen.getByTestId('acw-missing-retry'));
    await settle();
    expect(await screen.findByTestId('acw-codes-APPOINTMENT')).toBeOnTheScreen();
  });

  it('a contact that does not wait for a result, once the list is read: nothing to save', async () => {
    await renderRouter(APP_DIR, { initialUrl: '/' });
    await findSignedInHome();
    await screen.findByTestId(`acw-pending-${CONTACT_ID}`);
    await act(() => router.push(`/acw/${OTHER_CONTACT_ID}`));

    expect(await screen.findByText('Brak wyniku do zapisania')).toBeOnTheScreen();
    expect(server.calls(dispositionsRoute(OTHER_CONTACT_ID))).toHaveLength(0);
    await fireEvent.press(screen.getByTestId('acw-missing-back'));
    await findSignedInHome();
  });

  it('asks for a code before saving', async () => {
    await startAndOpenForm();
    await fireEvent.press(screen.getByTestId('acw-save'));
    expect(screen.getByTestId('acw-code-error')).toHaveTextContent(
      'Wybierz dyspozycję przed zapisem.',
    );
    expect(server.calls(dispositionRoute())).toHaveLength(0);
  });

  it('a failed save keeps the note on screen; the retry saves it', async () => {
    await startAndOpenForm();
    await fireEvent.press(screen.getByRole('radio', { name: 'Odmowa' }));
    await fireEvent.changeText(screen.getByTestId('acw-notes'), 'Notatka, której nie wolno zgubić');
    server.once(dispositionRoute(), networkDown()).on(dispositionRoute(), ok({}));

    await fireEvent.press(screen.getByTestId('acw-save'));
    await settle();

    expect(screen.getByTestId('acw-error')).toHaveTextContent(
      'Nie zapisano wyniku. Wpisane dane zostały w formularzu. Brak połączenia z serwerem. Sprawdź sieć i spróbuj ponownie.',
    );
    expect(screen.getByTestId('acw-notes')).toHaveDisplayValue('Notatka, której nie wolno zgubić');
    expect(screen.getByRole('radio', { name: 'Odmowa' })).toBeChecked();

    // Leaving the form and coming back keeps everything too (the form lives in memory).
    await act(() => router.back());
    await fireEvent.press(await screen.findByTestId(`acw-open-${CONTACT_ID}`));
    expect(await screen.findByTestId('acw-notes')).toHaveDisplayValue(
      'Notatka, której nie wolno zgubić',
    );

    listed = [];
    await fireEvent.press(screen.getByTestId('acw-save'));
    await settle();
    expect(await screen.findByText('Wynik zapisany')).toBeOnTheScreen();
    expect(server.calls(dispositionRoute())).toHaveLength(2);
  });

  it('an anonymised customer: the note is refused, the agent removes it and saves', async () => {
    await startAndOpenForm();
    await fireEvent.press(screen.getByRole('radio', { name: 'Odmowa' }));
    await fireEvent.changeText(screen.getByTestId('acw-notes'), 'Dane klienta');
    server.once(dispositionRoute(), problem(409, ANONYMIZED)).on(dispositionRoute(), ok({}));

    await fireEvent.press(screen.getByTestId('acw-save'));
    await settle();

    expect(screen.getByTestId('acw-error')).toHaveTextContent(/zanonimizowane \(RODO\)/);
    expect(screen.getByTestId('acw-notes')).toHaveDisplayValue('Dane klienta');
    await fireEvent.press(screen.getByTestId('acw-clear-notes'));
    expect(screen.getByTestId('acw-notes')).toHaveDisplayValue('');

    listed = [];
    await fireEvent.press(screen.getByTestId('acw-save'));
    await settle();
    expect(server.json(server.calls(dispositionRoute())[1]!)).toEqual({
      dispositionCode: 'REFUSED',
      notes: '',
    });
    expect(await screen.findByText('Wynik zapisany')).toBeOnTheScreen();
  });

  it('plans a callback with the native date and time dialogs', async () => {
    await startAndOpenForm();
    await fireEvent.press(screen.getByRole('radio', { name: 'Nie teraz' }));
    await fireEvent.press(screen.getByTestId('acw-callback-add'));
    expect(screen.getByTestId('acw-callback-phone')).toHaveDisplayValue('+15550100');

    const tomorrow = new Date();
    tomorrow.setDate(tomorrow.getDate() + 1);
    openPicker.mockImplementationOnce(
      (props: { mode: string; onValueChange: (e: unknown, d: Date) => void }) => {
        expect(props.mode).toBe('date');
        props.onValueChange({}, tomorrow);
      },
    );
    await fireEvent.press(screen.getByTestId('acw-callback-date'));
    const time = new Date();
    time.setHours(10, 30, 0, 0);
    openPicker.mockImplementationOnce(
      (props: { mode: string; onValueChange: (e: unknown, d: Date) => void }) => {
        expect(props.mode).toBe('time');
        props.onValueChange({}, time);
      },
    );
    await fireEvent.press(screen.getByTestId('acw-callback-time'));
    await settle();

    const expected = new Date(tomorrow);
    expected.setHours(10, 30, 0, 0);
    server
      .on(callbackRoute(), ok(callbackBody(expected.toISOString())))
      .on(dispositionRoute(), ok({}));
    listed = [];
    await fireEvent.press(screen.getByTestId('acw-save'));
    await settle();

    // S1: the callbacks of the contact are read before the one POST.
    expect(server.calls(relatedRoute())).toHaveLength(1);
    expect(server.calls(callbackRoute())).toHaveLength(1);
    expect(server.json(server.calls(callbackRoute())[0]!)).toEqual({
      phone: '+15550100',
      scheduledAt: expected.toISOString(),
    });
    expect(await screen.findByText(/^Oddzwonienie zaplanowane na /)).toBeOnTheScreen();
  });

  it('a callback scheduled earlier from this contact: not posted again, the success view says so', async () => {
    await startAndOpenForm();
    await fireEvent.press(screen.getByRole('radio', { name: 'Nie teraz' }));
    await fireEvent.press(screen.getByTestId('acw-callback-add'));
    server.once(relatedRoute(), ok([relatedCallback('2026-12-27T08:00:00Z')]));
    server.on(dispositionRoute(), ok({}));
    listed = [];
    await fireEvent.press(screen.getByTestId('acw-save'));
    await settle();

    expect(await screen.findByTestId('acw-saved-callback')).toHaveTextContent(
      /^Oddzwonienie z tej rozmowy było już zaplanowane wcześniej, na .+\. Termin i numer wpisane teraz nie zostały użyte\.$/,
    );
    expect(server.calls(callbackRoute())).toHaveLength(0);
  });

  it('a dismissed dialog changes nothing; a time too soon is refused before sending', async () => {
    await startAndOpenForm();
    await fireEvent.press(screen.getByRole('radio', { name: 'Nie teraz' }));
    await fireEvent.press(screen.getByTestId('acw-callback-add'));
    const before = screen.getByTestId('acw-callback-time').props.accessibilityLabel;
    openPicker.mockImplementationOnce((props: { onDismiss: () => void }) => props.onDismiss());
    await fireEvent.press(screen.getByTestId('acw-callback-time'));
    await settle();
    expect(screen.getByTestId('acw-callback-time').props.accessibilityLabel).toBe(before);

    // A dialog that cannot open (an APK without the native module) also keeps the value.
    openPicker.mockImplementationOnce(() => {
      throw new Error('RNCDatePicker missing');
    });
    await fireEvent.press(screen.getByTestId('acw-callback-time'));
    await settle();
    expect(screen.getByTestId('acw-callback-time').props.accessibilityLabel).toBe(before);

    // Today, one minute from now (also refused when that minute is already tomorrow).
    openPicker.mockImplementationOnce((props: { onValueChange: (e: unknown, d: Date) => void }) =>
      props.onValueChange({}, new Date()),
    );
    await fireEvent.press(screen.getByTestId('acw-callback-date'));
    await settle();
    const soon = new Date(Date.now() + 60_000);
    openPicker.mockImplementationOnce((props: { onValueChange: (e: unknown, d: Date) => void }) =>
      props.onValueChange({}, soon),
    );
    await fireEvent.press(screen.getByTestId('acw-callback-time'));
    await settle();
    await fireEvent.press(screen.getByTestId('acw-save'));

    expect(screen.getByTestId('acw-callback-time-error')).toHaveTextContent(
      'Wybierz termin co najmniej 5 minut od teraz.',
    );
    expect(server.calls(callbackRoute())).toHaveLength(0);
    expect(server.calls(dispositionRoute())).toHaveLength(0);
  });

  it('signing out wipes the ACW and its note (memory only, R36-05)', async () => {
    await startAndOpenForm();
    await fireEvent.changeText(screen.getByTestId('acw-notes'), 'Poufna notatka');
    await act(() => router.back());
    await findSignedInHome();

    await openTab('account');
    await fireEvent.press(await screen.findByTestId('sign-out'));
    expect(await screen.findByTestId('sign-in-email')).toBeOnTheScreen();

    expect(acw.getSnapshot()).toEqual({ entries: [], saved: {}, loaded: false, loadFailed: false });
    expect([...secureStoreValues().values()].join(' ')).not.toMatch(/Poufna|Kowalski|5550100/);
    // N1: an open date / time dialog does not stay over the sign-in screen.
    expect(DateTimePickerAndroid.dismiss).toHaveBeenCalledWith('date');
    expect(DateTimePickerAndroid.dismiss).toHaveBeenCalledWith('time');
  });
});
