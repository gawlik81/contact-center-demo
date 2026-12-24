/**
 * Local errors of the session. None of them carries a token or personal data. They tell the
 * caller that a request was NOT sent (or its answer was dropped); screens show nothing for
 * SessionEndedError (the session screen already changed).
 */

/** The session ended or was replaced while this call was running; its result was dropped. */
export class SessionEndedError extends Error {
  constructor() {
    super('The session ended');
    this.name = 'SessionEndedError';
  }
}

/** There is no session to authorize the request with. */
export class NoSessionError extends Error {
  constructor() {
    super('No session');
    this.name = 'NoSessionError';
  }
}

/**
 * The login is not finished (password change / TOTP pending): only those steps and logout may be
 * called (BE-347); the request was not sent.
 */
export class IncompleteSessionError extends Error {
  constructor() {
    super('The login is not finished');
    this.name = 'IncompleteSessionError';
  }
}

/** The token of the unfinished login expired (15 min): the agent signs in again. */
export class SignInExpiredError extends Error {
  constructor() {
    super('The unfinished login expired');
    this.name = 'SignInExpiredError';
  }
}
