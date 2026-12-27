import { useTranslation } from 'react-i18next';

import type { SignedOutNotice as Reason } from '@/services/auth';
import { Notice } from '@/shared/ui';

const TEXT = {
  sessionExpired: 'auth.notice.sessionExpired',
  signedOut: 'auth.notice.signedOut',
  roleNotAllowed: 'auth.notice.roleNotAllowed',
  mobileAppDisabled: 'errors.mobileAppDisabled',
  mobileRoleNotAllowed: 'auth.notice.mobileRoleNotAllowed',
  signInTimedOut: 'auth.notice.signInTimedOut',
} as const satisfies Record<Reason, string>;

/**
 * Why the agent is back on the sign-in screen. A plain sign-out is neutral; everything the agent
 * did not ask for (expired session, disabled app, wrong role) is a warning, not an error of theirs.
 */
export function SignedOutNotice({ reason }: { reason: Reason | null }) {
  const { t } = useTranslation();
  if (reason === null) return null;
  return (
    <Notice tone={reason === 'signedOut' ? 'neutral' : 'warning'} testID="signed-out-notice">
      {t(TEXT[reason])}
    </Notice>
  );
}
