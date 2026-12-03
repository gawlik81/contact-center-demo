import { HttpErrorResponse } from '@angular/common/http';

/**
 * Browser-specific wording for a failed dynamic `import()` / lazy chunk request:
 * - Chromium:  "Failed to fetch dynamically imported module: https://.../chunk-X.js"
 * - Firefox:   "error loading dynamically imported module"
 * - Safari:    "Importing a module script failed."
 * - MIME case: "Failed to load module script: ... MIME type of "text/html""
 * - webpack:   "Loading chunk 12 failed." / "Loading CSS chunk 12 failed."
 */
const CHUNK_LOAD_MESSAGE_PATTERNS: readonly RegExp[] = [
  /failed to fetch dynamically imported module/i,
  /error loading dynamically imported module/i,
  /importing a module script failed/i,
  /failed to load module script/i,
  /loading (css )?chunk \S+ failed/i,
  /ChunkLoadError/,
];

const MAX_UNWRAP_DEPTH = 4;

/**
 * True when the error (or anything wrapped inside it: `cause`, `rejection`, `error`) is a
 * chunk-load failure, which in practice means the page runs an outdated build whose hashed
 * chunks were removed by a newer deployment. Plain HTTP failures ("Failed to fetch") do not match.
 */
export function isChunkLoadError(error: unknown, depth = 0): boolean {
  if (error == null || depth > MAX_UNWRAP_DEPTH) return false;

  if (typeof error === 'string') {
    return CHUNK_LOAD_MESSAGE_PATTERNS.some((p) => p.test(error));
  }
  if (typeof error !== 'object') return false;
  // An HTTP failure is never a chunk-load failure, whatever its response body says.
  if (error instanceof HttpErrorResponse) return false;

  const candidate = error as {
    name?: unknown;
    message?: unknown;
    cause?: unknown;
    rejection?: unknown;
  };

  if (candidate.name === 'ChunkLoadError') return true;
  if (
    typeof candidate.message === 'string' &&
    CHUNK_LOAD_MESSAGE_PATTERNS.some((p) => p.test(candidate.message as string))
  ) {
    return true;
  }
  return (
    isChunkLoadError(candidate.cause, depth + 1) || isChunkLoadError(candidate.rejection, depth + 1)
  );
}
