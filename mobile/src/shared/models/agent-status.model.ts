// Copied from frontend/src/app/features/agent/models/agent-status.model.ts (type only).

export type AgentStatus = 'AVAILABLE' | 'BUSY' | 'BREAK' | 'AFTER_CONTACT' | 'OFFLINE';

export const ALL_AGENT_STATUSES: readonly AgentStatus[] = [
  'AVAILABLE',
  'BUSY',
  'BREAK',
  'AFTER_CONTACT',
  'OFFLINE',
];
