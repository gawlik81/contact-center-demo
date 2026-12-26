import { sessionCleanup } from '@/services/auth/session';
import { customerMemory } from '@/features/customers/customer-memory';
import { acw } from '@/features/disposition/acw';
import { dismissCallbackPickers } from '@/features/disposition/callback-picker';

/**
 * Personal data that lives in memory during a session is registered here, once, at app start
 * (imported by the root layout): every session end wipes it, whatever screen loaded it first.
 * A new in-memory store of customer or contact data (MOB-013, MOB-017) adds its task here.
 */
sessionCleanup.register(() => customerMemory.clear());
// Pending after-contact work: customer names, numbers, notes and callback drafts (MOB-009).
sessionCleanup.register(() => acw.clear());
// A callback date / time dialog must not stay over the sign-in screen (MOB-009 N1).
sessionCleanup.register(() => dismissCallbackPickers());
