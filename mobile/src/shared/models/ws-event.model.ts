// Copied from frontend/src/app/features/agent/models/ws-event.model.ts (events an agent receives).
// The contract is guarded by the golden JSON files shared with the backend and the web app
// (WebSocketEventGoldenJsonTest, ws-golden-fixtures.ts); MOB-007 wires them into the mobile tests.

import type { AgentStatus } from './agent-status.model';
import type { ContactType } from './contact.model';
import type { ServerInstant } from './server-instant.model';

export type WsEventType =
  | 'CALL_INCOMING'
  | 'CALL_OUTBOUND'
  | 'CALL_HANGUP'
  | 'CALL_TRANSFER_CONSULT'
  | 'CALL_BRIDGE_COMPLETE'
  | 'CALL_CONSULT_CANCELLED'
  | 'CALL_CONSULT_ANSWERED'
  | 'CALL_CONSULT_TRANSFERRED'
  | 'CALL_ANSWERED_BY_AGENT'
  | 'CALL_OFFER_WITHDRAWN'
  | 'AGENT_STATUS_CHANGED'
  | 'CONTACT_ASSIGNED'
  | 'QUEUE_UPDATE'
  | 'SUPERVISOR_METRICS'
  | 'CONTACT_MESSAGE_RECEIVED'
  | 'RECORDING_READY'
  | 'VOICE_ENDPOINT_CHANGED'
  | 'PONG';

export interface WsEvent {
  eventType: WsEventType;
  payload: unknown;
  /** Server send time; parse it as a ServerInstant, never with `new Date`. */
  timestamp?: ServerInstant;
}

export interface CallIncomingPayload {
  contactId: string;
  customerName: string;
  customerPhone: string;
  queueName: string;
  customerId?: string;
  lastContacts?: CallIncomingLastContact[] | null;
}

export interface CallIncomingLastContact {
  contactId: string;
  channel: string;
  status: string;
  startedAt: ServerInstant;
}

/** Same shape as CallIncomingPayload (backend uses CallIncomingPayload.from(callEvent)). */
export type CallOutboundPayload = Omit<CallIncomingPayload, 'lastContacts'>;

export interface CallHangupPayload {
  callId: string;
  contactId: string | null;
  agentId: string | null;
  from: string | null;
  to: string | null;
  eventType: string | null;
}

export interface ContactAssignedPayload {
  contactId: string;
  type: ContactType;
  customerName: string;
  customerIdentifier: string;
  queueName?: string;
  queueId?: string;
  customerId?: string;
  assignedAt?: ServerInstant | null;
}

export type AgentStatusChangeReason = 'PRESENCE_TIMEOUT';

export interface AgentStatusChangedPayload {
  agentId: string;
  status: AgentStatus;
  statusSince?: ServerInstant | null;
  /** `PRESENCE_TIMEOUT`: the server switched the agent to OFFLINE (BE-210). */
  reason?: AgentStatusChangeReason | null;
}

export interface ContactMessageReceivedPayload {
  contactId: string;
  channel: 'EMAIL' | 'SOCIAL';
  messageId: string;
  receivedAt: ServerInstant;
}

export interface RecordingReadyPayload {
  contactId: string;
}

/** The bridge of an attended transfer handed the customer over (sent to the initiator, BE-466). */
export interface CallConsultTransferredPayload {
  contactId: string;
  callId: string;
  secondLegCallId: string;
}

/**
 * CALL_OFFER_WITHDRAWN (BE-433): a ringing dialer / callback offer is no longer this agent's. It was
 * never connected, so there is nothing to hang up or to dispose of.
 */
export interface CallOfferWithdrawnPayload {
  callId: string;
  contactId: string;
  reason: 'NO_ANSWER' | 'REJECTED' | 'UNREACHABLE' | 'CANCELED';
}
