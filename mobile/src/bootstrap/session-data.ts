import { sessionCleanup } from '@/services/auth/session';
import { customerMemory } from '@/features/customers/customer-memory';

/**
 * Personal data that lives in memory during a session is registered here, once, at app start
 * (imported by the root layout): every session end wipes it, whatever screen loaded it first.
 * A new in-memory store of customer or contact data (MOB-013, MOB-017) adds its task here.
 */
sessionCleanup.register(() => customerMemory.clear());
