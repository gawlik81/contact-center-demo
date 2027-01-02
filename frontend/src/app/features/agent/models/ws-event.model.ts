import { AgentStatus } from './agent-status.model';
import { ContactType } from './contact-tab.model';
import { ServerInstant } from '../../../core/utils/server-instant';
import { QueueItemWire } from './queue-item.model';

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
  | 'PONG';

export interface WsEvent {
  eventType: WsEventType;
  payload: unknown;
  /** Server send time (ISO-8601 string; a numeric epoch-seconds value is still tolerated); use parseServerInstant, never `new Date`. */
  timestamp?: ServerInstant;
}

export interface CallIncomingPayload {
  contactId: string;
  customerName: string;
  customerPhone: string;
  queueName: string;
  customerId?: string;
  /** Last contacts of a known customer; `startedAt` is an ISO-8601 string (numeric epoch seconds still tolerated). */
  lastContacts?: CallIncomingLastContact[] | null;
}

export interface CallIncomingLastContact {
  contactId: string;
  channel: string;
  status: string;
  startedAt: ServerInstant;
}

/**
 * Payload dla eventu CALL_OUTBOUND (wychodzące połączenie kampanijne).
 *
 * Struktura identyczna z CallIncomingPayload — backend używa tego samego
 * CallIncomingPayload.from(callEvent). Pole customerPhone zawiera numer klienta
 * (pole `to` z CallEvent), queueName jest puste lub zawiera nazwę kampanii.
 */
export interface CallOutboundPayload {
  contactId: string;
  customerName: string;
  customerPhone: string;
  queueName: string;
  customerId?: string;
}

/**
 * Payload dla eventu CALL_TRANSFER_CONSULT – druga noga attended transfer.
 *
 * Backend wysyła ten event do agenta docelowego (Agent2) gdy Agent1 inicjuje konsultację.
 * Agent2 powinien wyświetlić powiadomienie o nadchodzącej konsultacji z kontekstem klienta.
 */
export interface CallTransferConsultPayload {
  /** Twilio SID drugiej nogi (CA_...) – wymagany do bridge i hangup */
  secondLegCallId: string;
  /** UUID oryginalnego kontaktu (klienta) – do wyświetlenia historii */
  originalContactId: string;
  /** UUID agenta inicjującego konsultację */
  originatingAgentId: string;
  /** Numer telefonu klienta */
  customerPhone: string;
  /** Wyświetlana nazwa klienta */
  customerName: string;
}

/**
 * Payload dla eventu CALL_BRIDGE_COMPLETE – attended transfer bridge zakończony.
 * Agent2 powinien zaktualizować session.contactId i tab.contactId na newContactId.
 */
export interface CallBridgeCompletePayload {
  /** Twilio SID drugiej nogi (CA_...) – identyfikuje bieżącą sesję Agent2 */
  secondLegCallId: string;
  /** UUID nowego kontaktu Agent2 – do dyspozycji, historii, hangup */
  newContactId: string;
  /** Nazwa kolejki z której pochodzi połączenie (przepisana z oryginalnego kontaktu) */
  queueName: string;
}

/**
 * Payload dla eventu CALL_HANGUP – zakończenie połączenia.
 *
 * callId  – Twilio SID (CA_...) lub wewnętrzny identyfikator sesji
 * contactId – UUID rekordu kontaktu w DB (może być null gdy brak persistowanego rekordu)
 */
export interface CallHangupPayload {
  callId: string;
  contactId: string | null;
  agentId: string | null;
  from: string | null;
  to: string | null;
  eventType: string | null;
}

/**
 * Payload dla eventu CALL_CONSULT_ANSWERED – cel konsultacji (Agent2 lub numer zewnętrzny)
 * odebrał połączenie konsultacyjne.
 *
 * Wysyłany przez backend do Agent1 (inicjatora attended transfer) gdy druga noga
 * jest faktycznie odebrana. Dopiero po tym evencie Agent1 powinien widzieć aktywny
 * przycisk "Przekaż" (attendedConnected=true).
 *
 * Struktura identyczna z CallHangupPayload – backend używa tego samego CallPayload.
 */
export interface CallConsultAnsweredPayload {
  callId: string;
  contactId: string | null;
  agentId: string | null;
  from: string | null;
  to: string | null;
  eventType: string | null;
}

/**
 * Payload dla eventu CALL_CONSULT_CANCELLED – Agent1 anulował konsultację przed bridge.
 *
 * Wysyłany przez backend do Agent2 gdy Agent1 rozłączy konsultację (drugą nogę)
 * bez wykonania bridge. Agent2 powinien zamknąć sesję konsultacji i wrócić do
 * stanu AVAILABLE – bez ekranu ACW (dyspozycji), ponieważ żaden kontakt nie
 * został przypisany do Agent2.
 *
 * Struktura identyczna z CallHangupPayload – backend używa tego samego CallPayload.
 */
export interface CallConsultCancelledPayload {
  callId: string;
  contactId: string | null;
  agentId: string | null;
  from: string | null;
  to: string | null;
  eventType: string | null;
}

/**
 * Payload of CALL_CONSULT_TRANSFERRED: the bridge handed the customer over. Sent to the initiator
 * of the attended transfer, and sent again when the bridge request is retried (BE-466).
 */
export interface CallConsultTransferredPayload {
  /** UUID of the original contact. */
  contactId: string;
  /** Call id of the original (customer) leg. */
  callId: string;
  /** Call id of the consultation leg the customer was bridged to. */
  secondLegCallId: string;
}

export interface ContactAssignedPayload {
  contactId: string;
  type: ContactType;
  customerName: string;
  customerIdentifier: string;
  queueName?: string;
  /** Queue the contact came from (per-queue limit, BE-156); absent from an old backend. */
  queueId?: string;
  customerId?: string;
  /** Instant of the assignment (ISO string or epoch seconds, see ServerInstant); absent from an old backend (the desktop then uses "now"). */
  assignedAt?: ServerInstant | null;
}

export interface AgentStatusChangedPayload {
  agentId: string;
  status: AgentStatus;
  /** UTC start of the status (epoch seconds over WS, ISO over REST); null/absent from an old backend. */
  statusSince?: ServerInstant | null;
  /**
   * Why the server changed the status on its own. `PRESENCE_TIMEOUT`: the agent was switched to
   * OFFLINE after the client stopped reporting presence (BE-210). Absent for ordinary changes
   * and from an old backend.
   */
  reason?: AgentStatusChangeReason | null;
  /**
   * Why the server put the agent on BREAK after a call on the phone (BE-357). Omitted when there
   * is none. Typed as string: unknown values are ignored (`toStatusReason`).
   */
  statusReason?: string | null;
}

export type AgentStatusChangeReason = 'PRESENCE_TIMEOUT';

export interface QueueUpdatePayload {
  items: QueueItemWire[];
}

export interface RecordingReadyPayload {
  contactId: string;
}

/**
 * Payload dla eventu CONTACT_MESSAGE_RECEIVED – kolejna wiadomość klienta w już przypisanym
 * kontakcie EMAIL/SOCIAL. Bez treści wiadomości: widok pobiera ją z API.
 */
export interface ContactMessageReceivedPayload {
  contactId: string;
  channel: 'EMAIL' | 'SOCIAL';
  messageId: string;
  receivedAt: ServerInstant;
}

/**
 * Payload of CALL_ANSWERED_BY_AGENT: the agent answered this call somewhere. Unicast to the agent,
 * so it also reaches tabs still ringing for it (FE-226).
 */
export interface CallAnsweredByAgentPayload {
  callId: string;
  contactId: string | null;
  /** Attempt id of the confirmed answer (BE-471); absent from an older backend. */
  answeredByAttemptId?: string | null;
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
