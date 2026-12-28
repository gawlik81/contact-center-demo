package com.contactcenter.domain.mobiledevice;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The ONLY place that builds and parses the Twilio Voice client identity of an agent (BE-355, ADR-18). Callers
 * (the Twilio adapter: dial, transfer, TwiML {@code <Client>}; the web voice token) never concatenate
 * {@code agent-} / {@code client:} themselves.
 *
 * <p>Formats:
 * <ul>
 *   <li>{@code WEB}: {@code agent-{userId}} (unchanged, the browser softphone registers with it);</li>
 *   <li>{@code MOBILE}: {@code agent_<userId without dashes>_<8 installation chars>}, the {@code voice_identity}
 *       of the agent's ONE active device (one identity per device, so two phones never ring together).</li>
 * </ul>
 *
 * <p><strong>Liveness (O1, BE-352):</strong> a Voice token cannot be revoked in Twilio (TTL 3600 s), so a revoked
 * device may still be registered there. The MOBILE address is therefore built ONLY from
 * {@link MobileDeviceService#findActiveDevice} (live in the database), never from a Twilio registration.
 *
 * <p><strong>Decision (owner, 2026-12-27) - no fallback to WEB:</strong> an agent whose {@code voice_endpoint} is
 * {@code MOBILE} but who has no live device gets NO dial target ({@link #resolve} returns empty). The call is not
 * silently moved to the browser the agent is not listening on; the caller skips the agent (routing re-queues,
 * attended transfer is refused). The column itself is repaired to {@code WEB} separately by
 * {@link AgentVoiceEndpointServiceImpl#get} / the device hooks; this resolver never writes it, so the answer for the
 * current attempt is "no target" even before the repair.
 *
 * <p>Liveness only, NOT freshness ({@code last_seen_at}): presence and routing (BE-358) already refuse a device that
 * has been silent past the tenant limit, but a call that was already assigned may still wake a device just past the
 * limit through push, so the dial-time check must not be tightened to freshness.
 *
 * <p>An id that is not an active, not deleted AGENT of the tenant has no {@code voice_endpoint} row; it keeps the
 * pre-BE-355 behaviour (a {@code WEB} address), the caller already validated the agent.
 *
 * <p>Transaction: {@link #resolve} is {@code REQUIRED} (joins the caller's transaction, otherwise opens its own). The
 * lazy sweep inside {@code findActiveDevice} may WRITE (revoke a dead device, switch the agent to WEB), so do not call
 * it from a transaction that holds other writes and must survive a failure here: an exception would mark that outer
 * transaction rollback-only. {@code REQUIRES_NEW} was rejected on purpose: the sweep locks the device and
 * {@code app_user} rows, and a second connection of the same thread could wait for locks the outer transaction
 * already holds (self-deadlock) and doubles the pool use on the call path. Today's callers (the Twilio adapter, a
 * request/webhook thread) run without a transaction. A race with a registration of the same agent can yield one
 * "no target" answer; callers treat it as retryable (the next attempt sees the new device).
 *
 * <p>Multi-tenancy: the tenant is passed explicitly (no {@code TenantContext} needed, safe on async threads); all
 * reads set the RLS variable themselves. Read only apart from the lazy sweep inside {@code findActiveDevice}.
 */
@Slf4j
@Service
public class AgentVoiceAddressResolver {

    private static final String WEB_PREFIX = "agent-";
    private static final String MOBILE_PREFIX = MobileVoiceIdentity.PREFIX;
    private static final Pattern MOBILE_IDENTITY = Pattern.compile(
            "^" + MOBILE_PREFIX + "([0-9a-fA-F]{32})_([A-Za-z0-9]{" + MobileVoiceIdentity.INSTALLATION_PART_LENGTH
                    + "})$");
    /** Strict 8-4-4-4-12 hex: {@code UUID.fromString} alone accepts shortened forms such as {@code 1-1-1-1-1}. */
    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final VoiceEndpointRepository voiceRepository;
    private final MobileDeviceService mobileDevices;

    AgentVoiceAddressResolver(VoiceEndpointRepository voiceRepository, MobileDeviceService mobileDevices) {
        this.voiceRepository = voiceRepository;
        this.mobileDevices = mobileDevices;
    }

    /**
     * Web identity {@code agent-{userId}}: the identity of the browser softphone (voice token) and of the WEB address.
     * Pure, no I/O.
     */
    public static String webIdentity(UUID userId) {
        return WEB_PREFIX + Objects.requireNonNull(userId, "userId").toString();
    }

    /** The WEB address without a database read (callers that already know the agent is on the browser). */
    public static AgentVoiceAddress webAddress(UUID userId) {
        return new AgentVoiceAddress(userId, VoiceEndpoint.WEB, webIdentity(userId));
    }

    /**
     * The address a call to this agent must be dialled to right now.
     *
     * @return the WEB address, the live MOBILE device's address, or EMPTY = no dial target (the agent chose MOBILE
     *         and has no live device; see the class Javadoc)
     */
    @Transactional
    public Optional<AgentVoiceAddress> resolve(UUID tenantId, UUID userId) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        VoiceEndpoint endpoint = voiceRepository.find(tenantId, userId)
                .map(VoiceEndpointRepository.Row::endpoint).orElse(VoiceEndpoint.WEB);
        if (endpoint != VoiceEndpoint.MOBILE) {
            return Optional.of(webAddress(userId));
        }
        Optional<MobileDeviceView> device = mobileDevices.findActiveDevice(tenantId, userId);
        if (device.isEmpty()) {
            log.debug("[VoiceAddress] Agent na kanale MOBILE bez żywego urządzenia - brak celu dzwonienia: "
                    + "tenant={}, userId={}", tenantId, userId);
            return Optional.empty();
        }
        String identity = device.get().voiceIdentity();
        Optional<UUID> owner = parseUserId(identity);
        if (owner.isEmpty() || !owner.get().equals(userId)) {
            // corrupted row: never dial an identity that is not provably this agent's
            log.error("[VoiceAddress] Identity urządzenia nie należy do agenta - brak celu dzwonienia: tenant={}, "
                    + "userId={}, deviceId={}", tenantId, userId, device.get().deviceId());
            return Optional.empty();
        }
        return Optional.of(new AgentVoiceAddress(userId, VoiceEndpoint.MOBILE, identity));
    }

    /**
     * Parses an identity ({@code agent-{uuid}} or {@code agent_<32 hex>_<8>}), optionally with the {@code client:}
     * prefix, into the agent's id.
     *
     * @return the user id, or EMPTY for anything that is not one of the two formats (never an exception)
     */
    public static Optional<UUID> parseUserId(String identityOrTarget) {
        return parse(identityOrTarget).map(AgentVoiceAddress::userId);
    }

    /**
     * Parses an identity or {@code client:<identity>} target. Both formats yield the same user id; the channel tells
     * which format it was (no liveness is implied).
     *
     * @return the parsed address, or EMPTY for {@code null}, a phone number or a malformed identity
     */
    public static Optional<AgentVoiceAddress> parse(String identityOrTarget) {
        if (identityOrTarget == null) {
            return Optional.empty();
        }
        String identity = identityOrTarget.startsWith(AgentVoiceAddress.CLIENT_PREFIX)
                ? identityOrTarget.substring(AgentVoiceAddress.CLIENT_PREFIX.length()) : identityOrTarget;
        if (identity.startsWith(WEB_PREFIX)) {
            return parseUuid(identity.substring(WEB_PREFIX.length()))
                    .map(id -> new AgentVoiceAddress(id, VoiceEndpoint.WEB, identity));
        }
        Matcher m = MOBILE_IDENTITY.matcher(identity);
        if (m.matches()) {
            String hex = m.group(1).toLowerCase(Locale.ROOT);
            String dashed = hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16) + "-"
                    + hex.substring(16, 20) + "-" + hex.substring(20);
            return parseUuid(dashed).map(id -> new AgentVoiceAddress(id, VoiceEndpoint.MOBILE, identity));
        }
        return Optional.empty();
    }

    /** Whether the target is a Twilio client target ({@code client:...}) and not a phone number. */
    public static boolean isClientTarget(String target) {
        return target != null && target.startsWith(AgentVoiceAddress.CLIENT_PREFIX);
    }

    /** The identity inside a {@code client:<identity>} target (for TwiML {@code <Client>}); the input otherwise. */
    public static String clientIdentityOf(String clientTarget) {
        return isClientTarget(clientTarget)
                ? clientTarget.substring(AgentVoiceAddress.CLIENT_PREFIX.length()) : clientTarget;
    }

    private static Optional<UUID> parseUuid(String value) {
        if (!UUID_TEXT.matcher(value).matches()) {
            return Optional.empty();
        }
        return Optional.of(UUID.fromString(value));
    }
}
