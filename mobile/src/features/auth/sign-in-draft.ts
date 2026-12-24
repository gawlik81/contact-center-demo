import { useSyncExternalStore } from 'react';

import { sessionCleanup } from '@/services/auth/session';
import type { PublicTenant } from '@/shared/models';

/**
 * What the agent entered on the earlier sign-in screens (e-mail, organizations found for it, the
 * chosen one). Memory only and never in a route URL (personal data); the password is not here, it
 * stays in the password screen's state. Cleared when the session ends.
 */
export interface SignInDraft {
  email: string;
  tenants: readonly PublicTenant[];
  tenantId: string | null;
}

const EMPTY: SignInDraft = { email: '', tenants: [], tenantId: null };

let draft: SignInDraft = EMPTY;
const listeners = new Set<() => void>();

export function getSignInDraft(): SignInDraft {
  return draft;
}

export function updateSignInDraft(change: Partial<SignInDraft>): void {
  draft = { ...draft, ...change };
  for (const listener of [...listeners]) listener();
}

export function clearSignInDraft(): void {
  if (draft === EMPTY) return;
  draft = EMPTY;
  for (const listener of [...listeners]) listener();
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function useSignInDraft(): SignInDraft {
  return useSyncExternalStore(subscribe, getSignInDraft, getSignInDraft);
}

sessionCleanup.register(clearSignInDraft);
