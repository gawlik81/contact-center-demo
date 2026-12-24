import { useCallback, useEffect, useState } from 'react';

import { RequestAbortedError, getMobileConfig, type HttpClient } from '@/services/api';

import { connectionFailure, type ConnectionStatus } from './connection-status';

/**
 * Checks that the backend answers (`GET /api/public/mobile/config`). Runs on mount and on
 * `retry()`; a new check aborts the previous one, and unmount aborts the running one.
 */
export function useServerCheck(client: HttpClient) {
  const [status, setStatus] = useState<ConnectionStatus>({ state: 'checking' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    getMobileConfig(client, controller.signal).then(
      () => {
        if (!controller.signal.aborted) setStatus({ state: 'ok' });
      },
      (error: unknown) => {
        if (controller.signal.aborted || error instanceof RequestAbortedError) return;
        setStatus(connectionFailure(error));
      },
    );
    return () => controller.abort();
  }, [client, attempt]);

  const retry = useCallback(() => {
    setStatus({ state: 'checking' });
    setAttempt((value) => value + 1);
  }, []);

  return { status, retry };
}
