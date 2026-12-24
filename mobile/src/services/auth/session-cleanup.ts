/**
 * Everything a session leaves in memory or on the device besides the tokens: customer data,
 * drafts, local reminders (MOB-008, MOB-016). Features register a clear function; the session runs
 * all of them when it ends (signed out, rejected refresh), each isolated from the others' errors.
 */
export class SessionCleanup {
  private readonly tasks = new Set<() => void | Promise<void>>();

  /** Returns the function that removes the registration. */
  register(task: () => void | Promise<void>): () => void {
    this.tasks.add(task);
    return () => {
      this.tasks.delete(task);
    };
  }

  async run(): Promise<void> {
    await Promise.all(
      [...this.tasks].map(async (task) => {
        try {
          await task();
        } catch {
          // One failing feature must not keep the others' data; nothing is logged (may hold PII).
        }
      }),
    );
  }
}
