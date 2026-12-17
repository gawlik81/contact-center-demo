package com.contactcenter.security;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Single source of truth for the broadcast STOMP destinations the platform publishes to and clients may subscribe to
 * (BE-229 allow-list, reused by the cross-instance WebSocket fan-out, BE-175).
 *
 * <p>Both the SUBSCRIBE authorization ({@link StompDestinationAuthorizationInterceptor}) and the fan-out receiver
 * ({@code WebSocketFanoutSubscriber}) validate against exactly these patterns, so a message arriving from the shared
 * Redis channel can never target a destination a client could not legitimately subscribe to (no {@code /user/**},
 * {@code /app/**}, wildcards or unknown prefixes). UUIDs are matched in canonical lower case.
 */
public final class StompDestinations {

    /** Unicast to one user: {@code /topic/user/{userId}/events}. */
    public static final String USER_EVENTS_FORMAT = "/topic/user/%s/events";
    /** Broadcast to supervisors of a tenant: {@code /topic/tenant/{tenantId}/supervisor}. */
    public static final String TENANT_SUPERVISOR_FORMAT = "/topic/tenant/%s/supervisor";
    /** Tenant topic for SUPERVISOR/ADMIN only (BE-235): {@code /topic/tenant/{tenantId}/agents}; nothing publishes to it. */
    public static final String TENANT_AGENTS_FORMAT = "/topic/tenant/%s/agents";

    /** Queued-contact snapshot for every role of a tenant: {@code /topic/tenant/{tenantId}/queue} (BE-235). */
    public static final String TENANT_QUEUE_FORMAT = "/topic/tenant/%s/queue";

    static final String UUID_REGEX = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    static final Pattern USER_EVENTS = Pattern.compile("/topic/user/(" + UUID_REGEX + ")/events");
    static final Pattern TENANT_TOPIC = Pattern.compile("/topic/tenant/(" + UUID_REGEX + ")/(agents|queue|supervisor)");

    /** Kind of a recognised broadcast destination. */
    public enum Kind { USER_EVENTS, TENANT_AGENTS, TENANT_QUEUE, TENANT_SUPERVISOR }

    /** Parsed allow-listed destination: its kind and the id embedded in the path (user id or tenant id). */
    public record Parsed(Kind kind, UUID id) {
        public boolean isTenantScoped() {
            return kind != Kind.USER_EVENTS;
        }
    }

    private StompDestinations() {
    }

    /** @return the parsed destination, or {@code null} when it is not one of the four allow-listed shapes. */
    public static Parsed parse(String destination) {
        if (destination == null) {
            return null;
        }
        Matcher user = USER_EVENTS.matcher(destination);
        if (user.matches()) {
            return new Parsed(Kind.USER_EVENTS, UUID.fromString(user.group(1)));
        }
        Matcher tenant = TENANT_TOPIC.matcher(destination);
        if (tenant.matches()) {
            Kind kind = switch (tenant.group(2)) {
                case "agents" -> Kind.TENANT_AGENTS;
                case "queue" -> Kind.TENANT_QUEUE;
                default -> Kind.TENANT_SUPERVISOR;
            };
            return new Parsed(kind, UUID.fromString(tenant.group(1)));
        }
        return null;
    }
}
