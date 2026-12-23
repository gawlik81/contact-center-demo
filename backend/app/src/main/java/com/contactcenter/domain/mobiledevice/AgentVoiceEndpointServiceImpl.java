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
 *       a second switch;</li>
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
        // the lazy sweep of findActiveDevice may switch the agent to WEB itself (it publishes its own event)
        boolean live = mobileDevices.findActiveDevice(tenantId, userId).isPresent();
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
        deviceRepository.lockAgent(tenantId, userId);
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
        return new VoiceEndpointState(target, now, target == VoiceEndpoint.MOBILE || isLive(tenantId, userId));
    }

    /** Column says MOBILE, no live device: switch to WEB under the agent lock, re-verifying first. */
    private VoiceEndpointState repairStaleMobile(UUID tenantId, UUID userId) {
        deviceRepository.lockAgent(tenantId, userId);
        if (mobileDevices.findActiveDevice(tenantId, userId).isPresent()) {
            VoiceEndpointRepository.Row row = requireAgent(tenantId, userId);
            return new VoiceEndpointState(row.endpoint(), row.changedAt(), true);
        }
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
