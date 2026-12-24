import { useEffect, useState } from 'react';

import { RequestAbortedError, type HttpClient } from '@/services/api';

/** The part of `GET /api/users/me` (UserResponse) the app shows. Personal data: memory only. */
export interface UserProfile {
  firstName?: string | null;
  lastName?: string | null;
}

/**
 * Name of the signed-in agent from `GET /api/users/me` (signed-in client: proves the token and
 * the refresh path work). Null until it arrives or when it fails: the screen falls back to the
 * e-mail from the token.
 */
export function useDisplayName(client: HttpClient, userId: string): string | null {
  const [name, setName] = useState<string | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    client.get<UserProfile>('/api/users/me', { signal: controller.signal }).then(
      (profile) => {
        if (controller.signal.aborted) return;
        const full = [profile?.firstName, profile?.lastName]
          .filter((part): part is string => typeof part === 'string' && part.trim() !== '')
          .join(' ');
        setName(full === '' ? null : full);
      },
      (error: unknown) => {
        if (controller.signal.aborted || error instanceof RequestAbortedError) return;
        setName(null);
      },
    );
    return () => controller.abort();
  }, [client, userId]);

  return name;
}
