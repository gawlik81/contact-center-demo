import { act, fireEvent, screen } from '@testing-library/react-native';
import { renderRouter } from 'expo-router/testing-library';
import { AccessibilityInfo } from 'react-native';

import { REFRESH_TOKEN_KEY } from '@/services/auth';
import { session } from '@/services/auth/session';

import { resetAppSession } from '../support/app-session';
import { WARM_UP_TIMEOUT_MS, warmUpScreenModules } from '../support/warm-up';
import i18n from '@/shared/i18n';
import type { PublicTenant } from '@/shared/models';

import { FakeServer, PROBLEMS, noContent, ok, problem } from '../support/fake-server';
import { secureStoreValues } from '../support/secure-store';
import { findSignedInHome, openTab } from '../support/tabs';
import { ME } from '../support/live';
import { accessToken, refreshToken } from '../support/tokens';

jest.mock('@/services/auth/session', () =>
  // eslint-disable-next-line @typescript-eslint/no-require-imports -- jest.mock factories cannot import.
  require('../support/app-session').sessionModuleWithFreshSessions(),
);

const APP_DIR = 'src/app';
const TENANT = { id: '11111111-2222-4333-8444-555555555555', name: 'Żółta Łódź sp. z o.o.' };
const OTHER = { id: '99999999-2222-4333-8444-555555555555', name: 'Druga Firma' };
const CONFIG = { android: { minVersion: '0.0.0', recommendedVersion: '0.0.0' } };

let server: FakeServer;

beforeAll(warmUpScreenModules, WARM_UP_TIMEOUT_MS);

beforeEach(async () => {
  server = new FakeServer();
  globalThis.fetch = server.fetch;
  secureStoreValues().clear();
  resetAppSession();
  await act(() => i18n.changeLanguage('pl'));
  server
    .on('GET /api/public/mobile/config', ok(CONFIG))
    .on('GET /api/users/me', ok(ME))
    .on('POST /api/auth/logout', noContent());
});

async function enterEmail(tenants: PublicTenant[] = [TENANT], superAdminAccount = false) {
  server.once('POST /api/public/tenants-by-email', ok({ tenants, superAdminAccount }));
  await renderRouter(APP_DIR, { initialUrl: '/' });
  await fireEvent.changeText(
    await screen.findByTestId('sign-in-email-input'),
    ' anna@example.com ',
  );
  await fireEvent.press(screen.getByTestId('sign-in-email-next'));
}

async function enterPassword(password = 'Secret123') {
  await fireEvent.changeText(await screen.findByTestId('sign-in-password-input'), password);
  await fireEvent.press(screen.getByTestId('sign-in-submit'));
}

const full = () => ({ accessToken: accessToken(), refreshToken: refreshToken() });

describe('sign-in flow', () => {
  it('one organization: e-mail -> password -> the Status tab', async () => {
    const tokens = full();
    server.once('POST /api/auth/login', ok(tokens));

    await enterEmail();
    expect(await screen.findByText(TENANT.name)).toBeOnTheScreen();
    await enterPassword();

    await findSignedInHome();
    expect(server.json(server.calls('POST /api/public/tenants-by-email')[0]!)).toEqual({
      email: 'anna@example.com',
    });
    expect(server.json(server.calls('POST /api/auth/login')[0]!)).toEqual({
      tenantId: TENANT.id,
      email: 'anna@example.com',
      password: 'Secret123',
    });
    expect(secureStoreValues().get(REFRESH_TOKEN_KEY)).toBe(tokens.refreshToken);
  });

  it('several organizations: the agent picks one first', async () => {
    server.once('POST /api/auth/login', ok(full()));

    await enterEmail([TENANT, OTHER]);
    await fireEvent.press(await screen.findByTestId('sign-in-organization-next'));
    expect(screen.getByText('Wybierz organizację.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('radio', { name: OTHER.name }));
    await fireEvent.press(screen.getByTestId('sign-in-organization-next'));
    await enterPassword();

    await findSignedInHome();
    expect(server.json(server.calls('POST /api/auth/login')[0]!)).toMatchObject({
      tenantId: OTHER.id,
    });
  });

  it('one organization with the mobile app off: stopped before the password (BE-407)', async () => {
    await enterEmail([{ ...TENANT, mobileAppEnabled: false }]);

    expect(await screen.findByTestId('sign-in-app-disabled')).toHaveTextContent(
      'Aplikacja mobilna jest wyłączona w tej organizacji. Skontaktuj się z administratorem albo korzystaj z aplikacji w przeglądarce.',
    );
    expect(screen.getByTestId('sign-in-email')).toBeOnTheScreen();
    expect(screen.queryByTestId('sign-in-password')).toBeNull();
    expect(server.calls('POST /api/auth/login')).toHaveLength(0);
  });

  it('several organizations: one with the mobile app off says so and cannot be used', async () => {
    server.once('POST /api/auth/login', ok(full()));

    await enterEmail([
      { ...TENANT, mobileAppEnabled: false },
      { ...OTHER, mobileAppEnabled: true },
    ]);
    expect(
      await screen.findByRole('radio', { name: `${TENANT.name}, Aplikacja mobilna wyłączona` }),
    ).toBeOnTheScreen();
    await fireEvent.press(
      screen.getByRole('radio', { name: `${TENANT.name}, Aplikacja mobilna wyłączona` }),
    );
    await fireEvent.press(screen.getByTestId('sign-in-organization-next'));

    expect(screen.getByTestId('sign-in-app-disabled')).toBeOnTheScreen();
    expect(screen.queryByTestId('sign-in-password')).toBeNull();

    await fireEvent.press(screen.getByRole('radio', { name: OTHER.name }));
    expect(screen.queryByTestId('sign-in-app-disabled')).toBeNull();
    await fireEvent.press(screen.getByTestId('sign-in-organization-next'));
    await enterPassword();
    await findSignedInHome();
    expect(server.json(server.calls('POST /api/auth/login')[0]!)).toMatchObject({
      tenantId: OTHER.id,
    });
  });

  it('429 of the organization lookup: the wait, a locked button, no step forward (BE-414)', async () => {
    server.once(
      'POST /api/public/tenants-by-email',
      problem(
        429,
        { type: 'https://contactcenter.io/errors/rate-limit-exceeded' },
        { 'Retry-After': '90' },
      ),
    );
    await renderRouter(APP_DIR, { initialUrl: '/' });
    await fireEvent.changeText(
      await screen.findByTestId('sign-in-email-input'),
      'anna@example.com',
    );
    await fireEvent.press(screen.getByTestId('sign-in-email-next'));

    const failure = await screen.findByTestId('auth-failure');
    expect(failure).toHaveTextContent(/^Za dużo prób wyszukania organizacji\. Odczekaj chwilę/);
    expect(failure).toHaveTextContent(/2 minuty/);
    expect(screen.getByTestId('auth-countdown', { includeHiddenElements: true })).toHaveTextContent(
      '1:30',
    );
    await fireEvent.press(screen.getByTestId('sign-in-email-next'));
    expect(server.calls('POST /api/public/tenants-by-email')).toHaveLength(1);
    expect(screen.queryByTestId('sign-in-password')).toBeNull();
    expect(screen.queryByTestId('sign-in-organization')).toBeNull();
  });

  it('429 from nginx without Retry-After: the same text for any e-mail, a 30 s lock, no retry', async () => {
    server.on(
      'POST /api/public/tenants-by-email',
      () => new Response('<html>429</html>', { status: 429 }),
    );
    await renderRouter(APP_DIR, { initialUrl: '/' });
    // The exact same text for both e-mails: it says nothing about whether one exists.
    for (const email of ['anna@example.com', 'nobody@example.org']) {
      await fireEvent.changeText(await screen.findByTestId('sign-in-email-input'), email);
      await fireEvent.press(screen.getByTestId('sign-in-email-next'));
      const failure = await screen.findByTestId('auth-failure');
      expect(
        screen.getByText(
          'Za dużo prób wyszukania organizacji. Odczekaj chwilę i spróbuj ponownie.',
        ),
      ).toBeOnTheScreen();
      expect(failure).toBeOnTheScreen();
      // The server named no wait: a short lock of the button anyway (N12).
      expect(
        screen.getByTestId('auth-countdown', { includeHiddenElements: true }),
      ).toHaveTextContent('0:30');
      await fireEvent.press(screen.getByTestId('sign-in-email-next'));
      await act(() => jest.advanceTimersByTime(31_000));
    }
    // Only the agent's presses once unlocked: nothing is retried by itself.
    expect(server.calls('POST /api/public/tenants-by-email')).toHaveLength(2);
    expect(screen.queryByTestId('sign-in-password')).toBeNull();
  });

  it('a wrong password says so, and never "session expired"', async () => {
    server.once('POST /api/auth/login', problem(401, PROBLEMS.invalidCredentials));

    await enterEmail();
    await enterPassword('WrongPass1');

    const announce = jest.spyOn(AccessibilityInfo, 'announceForAccessibility');

    expect(await screen.findByText('Nieprawidłowy e-mail lub hasło.')).toBeOnTheScreen();
    // TalkBack hears the error (a live region mounted with its text is often silent).
    expect(announce).toHaveBeenCalledWith('Nieprawidłowy e-mail lub hasło.');
    expect(screen.queryByText('Sesja wygasła. Zaloguj się ponownie.')).toBeNull();
    expect(screen.getByTestId('sign-in-password')).toBeOnTheScreen();
    expect(server.calls('POST /api/auth/refresh')).toHaveLength(0);
  });

  it('a too short password is stopped before the request', async () => {
    await enterEmail();
    await enterPassword('short');

    expect(await screen.findByText('Hasło ma co najmniej 8 znaków.')).toBeOnTheScreen();
    expect(server.calls('POST /api/auth/login')).toHaveLength(0);
  });

  it('a platform super-admin e-mail gets the "app for agents" message', async () => {
    await enterEmail([], true);

    expect(
      await screen.findByText(
        'Ta aplikacja jest przeznaczona dla agentów. Inne role korzystają z aplikacji w przeglądarce.',
      ),
    ).toBeOnTheScreen();
    expect(server.calls('POST /api/auth/login')).toHaveLength(0);
  });

  it('another role than AGENT is signed out right after the password', async () => {
    server.once(
      'POST /api/auth/login',
      ok({ ...full(), accessToken: accessToken({ role: 'SUPERVISOR' }) }),
    );

    await enterEmail();
    await enterPassword();

    expect(await screen.findByText(/Ta aplikacja jest przeznaczona dla agentów/)).toBeOnTheScreen();
    expect(server.calls('POST /api/auth/logout')).toHaveLength(1);
    expect(secureStoreValues().has(REFRESH_TOKEN_KEY)).toBe(false);
  });

  it('MFA: the code step, 429 with a countdown, then a good code', async () => {
    server
      .once(
        'POST /api/auth/login',
        ok({
          accessToken: accessToken({ pending: 'MFA' }),
          refreshToken: refreshToken(),
          mfaRequired: true,
        }),
      )
      .once(
        'POST /api/auth/mfa/verify',
        problem(429, PROBLEMS.rateLimited(90), { 'Retry-After': '90' }),
      )
      .once('POST /api/auth/mfa/verify', ok({ accessToken: accessToken() }));

    await enterEmail();
    await enterPassword();
    await fireEvent.changeText(await screen.findByTestId('verify-code-input'), '123456');

    expect(
      await screen.findByText('Za dużo błędnych kodów. Spróbuj ponownie za 2 minuty.'),
    ).toBeOnTheScreen();
    // The m:ss timer is for the eye; the screen reader hears the sentence once, not every second.
    expect(screen.queryByTestId('auth-countdown')).toBeNull();
    expect(
      await screen.findByTestId('auth-countdown', { includeHiddenElements: true }),
    ).toHaveTextContent(/^1:(30|29)$/);
    expect(screen.getByTestId('verify-code-submit')).toBeDisabled();
    expect(screen.getByTestId('verify-code-input')).toHaveDisplayValue('');
    // Nothing but the code step is called while the login is unfinished.
    expect(server.calls('GET /api/users/me')).toHaveLength(0);
    expect(server.calls('POST /api/auth/refresh')).toHaveLength(0);

    // renderRouter runs on Jest fake timers (system clock included): let the wait pass.
    await act(() => jest.advanceTimersByTime(60_000));
    expect(screen.getByTestId('auth-countdown', { includeHiddenElements: true })).toHaveTextContent(
      /^0:(30|29)$/,
    );
    expect(screen.getByTestId('verify-code-submit')).toBeDisabled();
    await act(() => jest.advanceTimersByTime(31_000));
    expect(screen.getByTestId('verify-code-submit')).toBeEnabled();
    await fireEvent.changeText(screen.getByTestId('verify-code-input'), '654321');

    await findSignedInHome();
  });

  it('a wrong code clears the field and says so', async () => {
    server
      .once(
        'POST /api/auth/login',
        ok({
          accessToken: accessToken({ pending: 'MFA' }),
          refreshToken: refreshToken(),
          mfaRequired: true,
        }),
      )
      .once('POST /api/auth/mfa/verify', problem(401, PROBLEMS.unauthorized));

    await enterEmail();
    await enterPassword();
    await fireEvent.changeText(await screen.findByTestId('verify-code-input'), '000000');

    expect(
      await screen.findByText('Nieprawidłowy kod. Sprawdź kod w aplikacji i wpisz go ponownie.'),
    ).toBeOnTheScreen();
    expect(screen.getByTestId('verify-code')).toBeOnTheScreen();
    expect(screen.getByTestId('verify-code-input')).toHaveDisplayValue('');
  });

  it('forced password change, then MFA, then the Status tab', async () => {
    server
      .once(
        'POST /api/auth/login',
        ok({
          accessToken: accessToken({ pending: 'PASSWORD_CHANGE' }),
          refreshToken: refreshToken(),
          passwordResetRequired: true,
        }),
      )
      .once(
        'POST /api/auth/change-password',
        ok({
          accessToken: accessToken({ pending: 'MFA' }),
          refreshToken: refreshToken(),
          mfaRequired: true,
        }),
      )
      .once('POST /api/auth/mfa/verify', ok({ accessToken: accessToken() }));

    await enterEmail();
    await enterPassword();
    await fireEvent.changeText(await screen.findByTestId('change-password-current'), 'Secret123');
    await fireEvent.changeText(screen.getByTestId('change-password-new'), 'NewSecret1');
    await fireEvent.changeText(screen.getByTestId('change-password-confirm'), 'NewSecret2');
    await fireEvent.press(screen.getByTestId('change-password-submit'));
    expect(screen.getByText('Hasła nie są takie same.')).toBeOnTheScreen();
    expect(server.calls('POST /api/auth/change-password')).toHaveLength(0);

    await fireEvent.changeText(screen.getByTestId('change-password-confirm'), 'NewSecret1');
    await fireEvent.press(screen.getByTestId('change-password-submit'));
    await fireEvent.changeText(await screen.findByTestId('verify-code-input'), '123456');

    await findSignedInHome();
  });

  it('cancelling an unfinished login goes back to the e-mail step', async () => {
    server.once(
      'POST /api/auth/login',
      ok({
        accessToken: accessToken({ pending: 'MFA' }),
        refreshToken: refreshToken(),
        mfaRequired: true,
      }),
    );

    await enterEmail();
    await enterPassword();
    await fireEvent.press(await screen.findByTestId('sign-in-cancel'));

    expect(await screen.findByTestId('sign-in-email')).toBeOnTheScreen();
    await act(() => session.settled());
    expect(server.calls('POST /api/auth/logout')).toHaveLength(1);
  });

  it('sign-out on the Account tab returns to the sign-in screen with a neutral "signed out"', async () => {
    server.once('POST /api/auth/login', ok(full()));
    await enterEmail();
    await enterPassword();
    await findSignedInHome();
    await openTab('account');

    await fireEvent.press(await screen.findByTestId('sign-out'));

    // The sign-in screen comes first; Keystore, Voice and /logout follow in the background.
    expect(await screen.findByText('Wylogowano.')).toBeOnTheScreen();
    await act(() => session.settled());
    expect(server.calls('POST /api/auth/logout')).toHaveLength(1);
    expect(secureStoreValues().has(REFRESH_TOKEN_KEY)).toBe(false);
  });
});
