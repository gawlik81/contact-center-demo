import { HttpErrorResponse } from '@angular/common/http';
import { isIncompleteAuthError } from '../../../core/services/auth-incomplete';

/** Call actions whose failure the agent has to hear about (transfers: transfer-error-message.ts). */
export type CallAction =
  /** No confirmation of an answer: the call rings again. */
  | 'answer'
  /** The server has the answer, but this tab has no audio yet: "Answer" connects it. */
  | 'answerAgain'
  /** No confirmation, but the audio is already connected. */
  | 'answerUnchecked'
  /** No confirmation and no audio, on a call the agent has since acted on. */
  | 'answerNeutral'
  | 'hangup'
  /** Hang-up refused because the call is still being connected (BE-433): the agent retries. */
  | 'hangupNotConnected'
  | 'reject'
  /** Another tab or device is answering and the server has not confirmed it yet. */
  | 'rejectWhileAnswering'
  | 'hold'
  | 'resume'
  | 'mute'
  | 'unmute'
  | 'bridge'
  /** A retried bridge got no usable answer: the outcome is still unknown. */
  | 'bridgeUnconfirmed'
  /** The server refuses to hang up until the bridge is retried: the customer may be handed over. */
  | 'bridgeRetryNeeded'
  /** An unconfirmed bridge turned out to be done; the call was closed on this side. */
  | 'bridgeHandedOver'
  /** The consultation leg is still tied to the call: the agent can cancel again. */
  | 'consultCancel'
  /** The consultation leg could not be dropped and there is nothing left to retry from. */
  | 'consultLeft';

export interface CallActionError {
  severity: 'error' | 'warning';
  key: string;
}

const KEY = 'agent.softphone.errors.action.';

/** Actions where "the server said no" and "we do not know" call for different advice. */
const HAS_UNCONFIRMED = new Set<CallAction>(['hold', 'resume', 'mute', 'unmute', 'bridge']);

/** `null` when something else already handles it (401 and incomplete MFA / password change). */
export function callActionErrorMessage(
  action: CallAction,
  error: HttpErrorResponse,
): CallActionError | null {
  if (error.status === 401 || isIncompleteAuthError(error)) return null;
  const unconfirmed = error.status === 0 || error.status >= 500;
  const suffix = unconfirmed && HAS_UNCONFIRMED.has(action) ? 'Unconfirmed' : '';
  return {
    severity: unconfirmed || action === 'hangup' ? 'error' : 'warning',
    key: `${KEY}${action}${suffix}`,
  };
}
