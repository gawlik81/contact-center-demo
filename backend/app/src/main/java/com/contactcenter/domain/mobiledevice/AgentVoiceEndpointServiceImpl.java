package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.mobiledevice.VoiceEndpointConflictException.Code;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * {@link AgentVoiceEndpointService}.
 *
 * <p><strong>Locks (always in this order, so no cycle with registration, routing or the dialer):</strong>
 * <ol>
 *   <li>advisory {@code amd:user:{tenant}:{user}} (the same key as registration; registration takes the installation
 *       lock before it, the switch never does) - serialises the switch with this agent's own registration and with
 *       a second switch. The wait is BOUNDED ({@code lock_timeout} in a savepoint, 503 on expiry). {@link #get} takes
 *       it FIRST whenever the column says {@code MOBILE} (before the liveness check, whose sweep locks the device
 *       row); a {@code WEB} row stays lock free;</li>
 *   <li>advisory per-agent assignment lock ({@code AgentAssignmentLock}) with a bounded wait, and under it the voice
 *       load probe - a call cannot be routed to the agent between the probe and the write;</li>
 *   <li>row lock (FOR SHARE) of the live device, for {@code MOBILE} - a revocation of that device by ANOTHER
 *       transaction (a hook, or another agent registering the same phone) waits for this transaction and afterwards
 *       switches the agent back to {@code WEB} in a statement with a fresh snapshot (see
 *       {@code AgentMobileDeviceRepository}); a revocation that committed first makes the liveness re-check fail.
 *       So {@code MOBILE} is never left committed on a device revoked by a transaction that has already finished
 *       (review BE-350 I1) and the shared-phone rewrite needs no lock of the other agent;</li>
 *   <li>the {@code app_user} row (the update).</li>
 * </ol>
 * The one case that can still leave the column {@code MOBILE} without a live device is a device that DIES without any
 * write (refresh family expired or revoked by a key change): the column is then stale, which is why readers verify
 * liveness (M2) and {@link #get} repairs it.
 */
@Slf4j
@Service
public class AgentVoiceEndpointServiceImpl implements AgentVoiceEndpointService {

    private final VoiceEndpointRepository voiceRepository;
    private final AgentMobileDeviceRepository deviceRepository;
    private final MobileDeviceService mobileDevices;
    private final VoiceEndpointEventPublisher events;
    private final Clock clock;

    @Autowired
    public AgentVoiceEndpointServiceImpl(VoiceEndpointRepository voiceRepository,
                                         AgentMobileDeviceRepository deviceRepository,
                                         MobileDeviceService mobileDevices, VoiceEndpointEventPublisher events) {
        this(voiceRepository, deviceRepository, mobileDevices, events, Clock.systemUTC());
    }

    AgentVoiceEndpointServiceImpl(VoiceEndpointRepository voiceRepository,
                                  AgentMobileDeviceRepository deviceRepository, MobileDeviceService mobileDevices,
                                  VoiceEndpointEventPublisher events, Clock clock) {
        this.voiceRepository = voiceRepository;
        this.deviceRepository = deviceRepository;
        this.mobileDevices = mobileDevices;
        this.events = events;
        this.clock = clock;
    }

    @Override
    @Transactional
    public VoiceEndpointState get(UUID tenantId, UUID userId) {
        VoiceEndpointRepository.Row row = requireAgent(tenantId, userId);
        if (row.endpoint() != VoiceEndpoint.MOBILE) {
            // WEB needs no repair and takes no lock after this point; the lazy sweep of findActiveDevice (device row
            // first, app_user only when the column is not WEB) is the same order as every other sweep
            return new VoiceEndpointState(row.endpoint(), row.changedAt(), isLive(tenantId, userId));
        }
        // MOBILE: the agent lock FIRST (bounded wait), only then the liveness check, whose lazy sweep takes the device
        // row (review BE-353 M1: sweep-then-lock deadlocked with a PUT / registration of the same agent)
        voiceRepository.lockAgentBounded(tenantId, userId);
        row = requireAgent(tenantId, userId);          // a hook may have switched the agent before we got the lock
        boolean live = isLive(tenantId, userId);       // may switch the agent to WEB itself (publishes its own event)
        if (row.endpoint() == VoiceEndpoint.MOBILE && !live) {
            return repairStaleMobile(tenantId, userId);
        }
        return new VoiceEndpointState(row.endpoint(), row.changedAt(), live);
    }

    @Override
    @Transactional
    public VoiceEndpointState switchTo(UUID tenantId, UUID userId, VoiceEndpoint target) {
        java.util.Objects.requireNonNull(target, "target voice endpoint is required");
        requireAgent(tenantId, userId);
        voiceRepository.lockAgentBounded(tenantId, userId);
        // read under the agent lock: only this agent's switches write MOBILE, hooks only write WEB
        VoiceEndpointRepository.Row current = requireAgent(tenantId, userId);
        if (target == VoiceEndpoint.WEB && current.endpoint() == VoiceEndpoint.WEB) {
            return new VoiceEndpointState(VoiceEndpoint.WEB, current.changedAt(), isLive(tenantId, userId));
        }

        // assignment lock BEFORE any device row lock (routing takes it first and may sweep device rows under it)
        boolean busy = voiceRepository.hasVoiceLoadUnderLock(tenantId, userId);

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (target == VoiceEndpoint.MOBILE) {
            // M2: liveness from findActiveDevice (refresh family, active agent, tenant flag), never the column alone
            MobileDeviceView device = mobileDevices.findActiveDevice(tenantId, userId).orElseThrow(
                    () -> noDevice());
            if (!deviceRepository.lockLiveDevice(tenantId, userId, device.deviceId(), now)) {
                throw noDevice();
            }
            if (current.endpoint() == VoiceEndpoint.MOBILE) {
                return new VoiceEndpointState(VoiceEndpoint.MOBILE, current.changedAt(), true);
            }
        }
        if (busy) {
            throw new VoiceEndpointConflictException(Code.CALL_IN_PROGRESS,
                    "Kanału głosowego nie można zmienić w trakcie rozmowy");
        }

        if (!voiceRepository.update(tenantId, userId, target, now)) {
            // cannot happen under the agent lock (a concurrent WEB switch by a hook is the only writer): re-read
            VoiceEndpointRepository.Row now2 = requireAgent(tenantId, userId);
            return new VoiceEndpointState(now2.endpoint(), now2.changedAt(), isLive(tenantId, userId));
        }
        events.publish(tenantId, List.of(userId), target, now, VoiceEndpointEventPublisher.REASON_USER_SELECTED);
        log.info("[VoiceEndpoint] Zmiana kanału głosowego: tenant={}, userId={}, endpoint={}", tenantId, userId,
                target);
        // MOBILE was written only after a live device was locked above; WEB needs ONE liveness read for the flag
        boolean live = target == VoiceEndpoint.MOBILE || isLive(tenantId, userId);
        return new VoiceEndpointState(target, now, live);
    }

    /**
     * Column says MOBILE, no live device (verified by the caller under the agent lock, which registration also needs,
     * so no device can appear meanwhile): switch to WEB. When a sweep or a hook was faster the {@code update} changes
     * nothing and no second event is sent.
     */
    private VoiceEndpointState repairStaleMobile(UUID tenantId, UUID userId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (voiceRepository.update(tenantId, userId, VoiceEndpoint.WEB, now)) {
            events.publish(tenantId, List.of(userId), VoiceEndpoint.WEB, now,
                    VoiceEndpointEventPublisher.REASON_DEVICE_UNAVAILABLE);
            log.info("[VoiceEndpoint] Naprawiono nieaktualny kanał MOBILE bez żywego urządzenia: tenant={}, "
                    + "userId={}", tenantId, userId);
        }
        VoiceEndpointRepository.Row row = requireAgent(tenantId, userId);
        return new VoiceEndpointState(VoiceEndpoint.WEB, row.changedAt(), false);
    }

    private boolean isLive(UUID tenantId, UUID userId) {
        return mobileDevices.findActiveDevice(tenantId, userId).isPresent();
    }

    private static VoiceEndpointConflictException noDevice() {
        return new VoiceEndpointConflictException(Code.NO_ACTIVE_DEVICE,
                "Brak aktywnego urządzenia mobilnego - zaloguj się w aplikacji mobilnej");
    }

    /** The user is an active, not deleted AGENT of THIS tenant (tenant/user consistency before any write). */
    private VoiceEndpointRepository.Row requireAgent(UUID tenantId, UUID userId) {
        return voiceRepository.find(tenantId, userId)
                .orElseThrow(() -> new CrossTenantAccessException(userId, tenantId, null));
    }
}
