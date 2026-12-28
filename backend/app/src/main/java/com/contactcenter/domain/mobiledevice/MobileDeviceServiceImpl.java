package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.ConflictException;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.exception.MobileAccessDeniedException;
import com.contactcenter.domain.exception.MobileAccessDeniedException.Code;
import com.contactcenter.domain.websocket.SessionCloseReason;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.contactcenter.domain.mobiledevice.AgentMobileDeviceRepository.RevokeResult;
import com.contactcenter.domain.mobiledevice.AgentMobileDeviceRepository.Scope;

/**
 * {@link MobileDeviceService}, {@link MobileDeviceRevoker} and {@link MobileDeviceRetention} on top of
 * {@link AgentMobileDeviceRepository}. See the repository for the row level security rules.
 *
 * <p>Tenant/user consistency: {@code assertSameTenant} runs only when a {@code TenantContext} exists (the repository's
 * {@code guardTenant}); on the paths without one (refresh, jobs, hooks) the guard is {@code findActiveUserRole}, which
 * only returns a user that is active, not deleted and belongs to THE tenant of the call, before any write. On insert
 * the entity is built from the same command, so a tenant comparison there would be a tautology.
 *
 * <p>No refresh token, access token or push token is ever logged or stored here: only ids of the tenant, the agent and
 * the device.
 */
@Slf4j
@Service
public class MobileDeviceServiceImpl implements MobileDeviceService, MobileDeviceRevoker, MobileDeviceRetention {

    /** Platforms the registry accepts (CHECK chk_amd_platform; iOS needs its own migration). */
    static final Set<String> SUPPORTED_PLATFORMS = Set.of("ANDROID");
    private static final String AGENT_ROLE = "AGENT";
    /** Upper bound of one {@link #findLiveDevices} page. */
    static final int MAX_PAGE_SIZE = 1000;

    private final AgentMobileDeviceRepository repository;
    private final VoiceEndpointEventPublisher events;
    private final Duration lastSeenWriteInterval;
    private final Duration retention;
    private final Duration mobileSessionTtl;
    /** Web refresh TTL ({@code jwt.refresh-token-ttl-seconds}): what a family falls back to when its device goes. */
    private final Duration webSessionTtl;
    private final Clock clock;

    /** Default of {@code auth.mobile-session.refresh-token-ttl}: sliding inactivity TTL of a mobile refresh family. */
    static final Duration DEFAULT_MOBILE_SESSION_TTL = Duration.ofDays(30);
    /** Default of {@code jwt.refresh-token-ttl-seconds}. */
    static final Duration DEFAULT_WEB_SESSION_TTL = Duration.ofDays(7);

    @Autowired
    public MobileDeviceServiceImpl(AgentMobileDeviceRepository repository, VoiceEndpointEventPublisher events,
                                   @Value("${mobile-device.last-seen-write-interval:PT60S}") Duration lastSeenWriteInterval,
                                   @Value("${mobile-device.retention:P90D}") Duration retention,
                                   @Value("${auth.mobile-session.refresh-token-ttl:P30D}") Duration mobileSessionTtl,
                                   @Value("${jwt.refresh-token-ttl-seconds:604800}") long webSessionTtlSeconds) {
        this(repository, events, lastSeenWriteInterval, retention, mobileSessionTtl,
                Duration.ofSeconds(webSessionTtlSeconds), Clock.systemUTC());
    }

    MobileDeviceServiceImpl(AgentMobileDeviceRepository repository, VoiceEndpointEventPublisher events,
                            Duration lastSeenWriteInterval, Duration retention, Clock clock) {
        this(repository, events, lastSeenWriteInterval, retention, DEFAULT_MOBILE_SESSION_TTL,
                DEFAULT_WEB_SESSION_TTL, clock);
    }

    MobileDeviceServiceImpl(AgentMobileDeviceRepository repository, VoiceEndpointEventPublisher events,
                            Duration lastSeenWriteInterval, Duration retention, Duration mobileSessionTtl,
                            Duration webSessionTtl, Clock clock) {
        if (lastSeenWriteInterval == null || lastSeenWriteInterval.isNegative()) {
            throw new IllegalStateException("mobile-device.last-seen-write-interval must not be negative");
        }
        if (retention == null || retention.isNegative() || retention.isZero()) {
            throw new IllegalStateException("mobile-device.retention must be positive");
        }
        if (webSessionTtl == null || webSessionTtl.isNegative() || webSessionTtl.isZero()) {
            throw new IllegalStateException("jwt.refresh-token-ttl-seconds must be positive");
        }
        if (mobileSessionTtl == null || mobileSessionTtl.isNegative() || mobileSessionTtl.isZero()) {
            throw new IllegalStateException("auth.mobile-session.refresh-token-ttl must be positive");
        }
        this.repository = repository;
        this.events = events;
        this.lastSeenWriteInterval = lastSeenWriteInterval;
        this.retention = retention;
        this.mobileSessionTtl = mobileSessionTtl;
        this.webSessionTtl = webSessionTtl;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------------------
    // MobileDeviceService
    // ------------------------------------------------------------------------------------------------------------

    @Override
    @Transactional
    public MobileDeviceView register(RegisterMobileDeviceCommand cmd) {
        String platform = cmd.platform() == null ? null : cmd.platform().trim().toUpperCase(java.util.Locale.ROOT);
        if (platform == null || !SUPPORTED_PLATFORMS.contains(platform)) {
            throw new BusinessValidationException("Nieobsługiwana platforma urządzenia");
        }
        if (cmd.authSessionId() == null) {
            throw new BusinessValidationException(
                    "Sesja logowania nie ma identyfikatora - zaloguj się ponownie, aby zarejestrować urządzenie");
        }
        requireMobileAppEnabled(cmd.tenantId());
        requireActiveAgent(cmd.tenantId(), cmd.userId());

        repository.lockRegistration(cmd.tenantId(), cmd.installationId(), cmd.userId());
        Instant now = clock.instant();
        // a family that died between the JwtAuthFilter and here would give a born-dead row (and would replace the
        // agent's previous good device for nothing): refuse, the app has to log in again
        if (!repository.isFamilyLive(cmd.userId(), cmd.authSessionId(), now)) {
            throw new ConflictException("Sesja logowania wygasła - zaloguj się ponownie, aby zarejestrować urządzenie");
        }

        // liveness BEFORE the revocations (the agent's own device being replaced still counts): decides below whether a
        // MOBILE left in the column is stale. Read under the agent lock, so no switch of this agent interleaves.
        boolean hadLiveDevice = repository.findLiveActiveByUser(cmd.tenantId(), cmd.userId(), now).isPresent();

        // a phone is used by one agent at a time: other agents' rows of this installation are revoked, and those
        // agents fall back to the web channel; the agent's own other device is replaced (the channel stays MOBILE)
        RevokeResult shared = revoke(Scope.INSTALLATION_OTHER_USERS, cmd.tenantId(), cmd.userId(),
                cmd.installationId(), null, MobileDeviceRevokeReasons.REPLACED, true, now, cmd.authSessionId());
        RevokeResult own = revoke(Scope.USER_OTHER_INSTALLATIONS, cmd.tenantId(), cmd.userId(),
                cmd.installationId(), null, MobileDeviceRevokeReasons.REPLACED, false, now, cmd.authSessionId());

        if (!hadLiveDevice) {
            // owner decision 2026-12-23: a MOBILE with no live device before this registration is stale (hook lost,
            // device died without a write); the agent must choose the phone again (ADR-18, last conscious takeover)
            Instant at = now.truncatedTo(ChronoUnit.MICROS);
            if (repository.resetStaleMobile(cmd.tenantId(), cmd.userId(), at)) {
                events.publish(cmd.tenantId(), List.of(cmd.userId()), VoiceEndpoint.WEB, at,
                        VoiceEndpointEventPublisher.REASON_DEVICE_UNAVAILABLE);
                log.info("[MobileDevice] Rejestracja zresetowała nieaktualny kanał MOBILE na WEB: tenant={}, userId={}",
                        cmd.tenantId(), cmd.userId());
            }
        }

        // BE-354: the family the device is bound to gets the mobile TTL now (the login row was written with the web one,
        // before the device was known); later rotations read the binding themselves
        repository.extendRefreshFamily(cmd.tenantId(), cmd.userId(), cmd.authSessionId(), now,
                now.plus(mobileSessionTtl));

        Instant threshold = now.minus(lastSeenWriteInterval);
        Optional<AgentMobileDevice> existing = repository.findByInstallation(cmd.tenantId(), cmd.userId(),
                cmd.installationId());
        AgentMobileDevice device;
        boolean reactivated = false;
        if (existing.isPresent()) {
            device = existing.get();
            reactivated = device.isRevoked();
            device.refresh(platform, cmd.authSessionId(), cmd.appVersion(), cmd.osVersion(), cmd.deviceModel(), now,
                    threshold);
            device = repository.update(cmd.tenantId(), device);
        } else {
            device = repository.insert(cmd.tenantId(), AgentMobileDevice.register(cmd.tenantId(), cmd.userId(),
                    cmd.installationId(), platform, cmd.authSessionId(), cmd.appVersion(), cmd.osVersion(),
                    cmd.deviceModel(), now));
        }
        log.info("[MobileDevice] Zarejestrowano urządzenie: tenant={}, userId={}, deviceId={}, reactivated={}, "
                        + "replacedOwn={}, replacedOtherAgents={}", cmd.tenantId(), cmd.userId(), device.getId(),
                reactivated, own.revoked(), shared.revoked());
        return MobileDeviceView.of(device);
    }

    @Override
    @Transactional
    public void unregister(UUID tenantId, UUID userId, UUID installationId) {
        // no mobile_app_enabled check on purpose: when SUPER_ADMIN switches the app off the agent must still be able
        // to drop the device (review BE-350, M2); only an active AGENT of the tenant may call it
        requireActiveAgent(tenantId, userId);
        repository.lockRegistration(tenantId, installationId, userId);
        // scoped to the CALLER's user id: an installation id of another agent matches nothing (and is not revealed)
        RevokeResult r = revoke(Scope.USER_INSTALLATION, tenantId, userId, installationId, null,
                MobileDeviceRevokeReasons.UNREGISTERED, true, clock.instant());
        log.info("[MobileDevice] Wyrejestrowano urządzenie: tenant={}, userId={}, revoked={}", tenantId, userId,
                r.revoked());
    }

    @Override
    @Transactional
    public Optional<MobileDeviceView> findActiveDevice(UUID tenantId, UUID userId) {
        Instant now = clock.instant();
        Optional<AgentMobileDevice> live = repository.findLiveActiveByUser(tenantId, userId, now);
        if (live.isPresent()) {
            return live.map(MobileDeviceView::of);
        }
        // no live device: an active row whose family is dead or whose owner is no longer an active agent is stale,
        // clean it up so the agent is back on WEB. The write happens ONLY when such a row exists, so that agents
        // without a device (the common case) cost one index probe and the method stays usable in read-only
        // transactions for them.
        if (!repository.existsActiveByUser(tenantId, userId)) {
            return Optional.empty();
        }
        RevokeResult swept = revoke(Scope.USER_DEAD, tenantId, userId, null, null,
                MobileDeviceRevokeReasons.SESSION_ENDED, true, now);
        if (swept.revoked() > 0) {
            log.info("[MobileDevice] Urządzenie bez żywej sesji unieważnione przy odczycie: tenant={}, userId={}",
                    tenantId, userId);
        }
        return Optional.empty();
    }

    @Override
    @Transactional
    public Optional<MobileDeviceView> findActiveDevice(UUID tenantId, UUID userId, UUID installationId) {
        Optional<AgentMobileDevice> live = repository.findLiveActiveByInstallation(tenantId, userId, installationId,
                clock.instant());
        if (live.isEmpty()) {
            findActiveDevice(tenantId, userId); // lazy cleanup of a stale row of the agent
        }
        return live.map(MobileDeviceView::of);
    }

    @Override
    @Transactional
    public List<MobileDeviceView> findLiveDevices(UUID tenantId, UUID afterDeviceId, int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw new BusinessValidationException("limit must be 1.." + MAX_PAGE_SIZE);
        }
        return repository.findLiveActiveByTenant(tenantId, afterDeviceId, limit, clock.instant()).stream()
                .map(MobileDeviceView::of).toList();
    }

    @Override
    @Transactional
    public boolean touchLastSeen(UUID tenantId, UUID userId, UUID installationId) {
        Instant now = clock.instant();
        return repository.touchLastSeen(tenantId, userId, installationId, now, now.minus(lastSeenWriteInterval));
    }

    @Override
    @Transactional
    public boolean isSessionBoundToActiveDevice(UUID tenantId, UUID userId, UUID sessionId) {
        if (tenantId == null || userId == null || sessionId == null) {
            return false;
        }
        return repository.existsActiveBoundToSession(tenantId, userId, sessionId);
    }

    @Override
    @Transactional
    public Optional<Duration> mobileRefreshTtl(UUID tenantId, UUID userId, UUID sessionId) {
        // the tenant flag too (review S2): if the revocation hook of "mobile app off" was lost, no rotation may grant the
        // long TTL to a device of a tenant that no longer has the app
        if (tenantId == null || userId == null || sessionId == null) {
            return Optional.empty();
        }
        // FOR SHARE on the device row (review N1): a concurrent revocation waits for the rotation's commit. Call this
        // BEFORE the rotation touches any refresh row (lock order device row -> refresh rows, see the repository).
        return repository.lockActiveBoundToSession(tenantId, userId, sessionId)
                && repository.isMobileAppEnabled(tenantId) ? Optional.of(mobileSessionTtl) : Optional.empty();
    }

    @Override
    public boolean isMobileAppEnabled(UUID tenantId) {
        return tenantId != null && repository.isMobileAppEnabled(tenantId);
    }

    @Override
    public int mobileRingTimeoutSeconds(UUID tenantId) {
        return tenantId == null ? com.contactcenter.domain.tenant.Tenant.DEFAULT_MOBILE_RING_TIMEOUT_SECONDS
                : repository.mobileRingTimeoutSeconds(tenantId);
    }

    @Override
    public int mobileAfterContactSeconds(UUID tenantId) {
        return tenantId == null ? Tenant.DEFAULT_MOBILE_AFTER_CONTACT_SECONDS
                : repository.mobileAfterContactSeconds(tenantId);
    }

    @Override
    public int mobilePresenceMaxSilenceMinutes(UUID tenantId) {
        if (tenantId == null) {
            return com.contactcenter.domain.tenant.Tenant.DEFAULT_MOBILE_PRESENCE_MAX_SILENCE_MINUTES;
        }
        int v = repository.mobilePresenceMaxSilenceMinutes(tenantId);
        return v < com.contactcenter.domain.tenant.Tenant.MIN_MOBILE_PRESENCE_MAX_SILENCE_MINUTES
                || v > com.contactcenter.domain.tenant.Tenant.MAX_MOBILE_PRESENCE_MAX_SILENCE_MINUTES
                ? com.contactcenter.domain.tenant.Tenant.DEFAULT_MOBILE_PRESENCE_MAX_SILENCE_MINUTES : v;
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Map<UUID, MobileAgentState> findMobileAgentStates(UUID tenantId,
                                                                       java.util.Collection<UUID> userIds) {
        if (tenantId == null || userIds == null || userIds.isEmpty()) {
            return java.util.Map.of();
        }
        Instant now = clock.instant();
        java.util.Map<UUID, MobileAgentState> result = new java.util.HashMap<>();
        List<UUID> ids = new java.util.ArrayList<>(new java.util.LinkedHashSet<>(userIds));
        for (int from = 0; from < ids.size(); from += MAX_PAGE_SIZE) {
            List<UUID> chunk = ids.subList(from, Math.min(ids.size(), from + MAX_PAGE_SIZE));
            repository.findMobileAgentStates(tenantId, chunk, now).forEach(s -> result.put(s.userId(), s));
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Set<UUID> findMobileChannelUserIds(UUID tenantId, java.util.Collection<UUID> userIds) {
        if (tenantId == null || userIds == null || userIds.isEmpty()) {
            return java.util.Set.of();
        }
        java.util.Set<UUID> result = new java.util.HashSet<>();
        List<UUID> ids = new java.util.ArrayList<>(new java.util.LinkedHashSet<>(userIds));
        for (int from = 0; from < ids.size(); from += MAX_PAGE_SIZE) {
            result.addAll(repository.findMobileChannelUserIds(tenantId,
                    ids.subList(from, Math.min(ids.size(), from + MAX_PAGE_SIZE))));
        }
        return result;
    }

    @Override
    @Transactional
    public void heartbeat(UUID tenantId, UUID userId, UUID installationId) {
        if (touchLastSeen(tenantId, userId, installationId)) {
            return;
        }
        // 0 rows = throttled (fine) or no active device (the app must register again)
        if (!repository.existsActiveByInstallation(tenantId, userId, installationId)) {
            throw new MobileAccessDeniedException(Code.MOBILE_DEVICE_NOT_ACTIVE,
                    "Urządzenie nie jest aktywne - zarejestruj je ponownie");
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // MobileDeviceRevoker
    // ------------------------------------------------------------------------------------------------------------

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int revokeDevicesOfUser(UUID tenantId, UUID userId, SessionCloseReason reason) {
        if (tenantId == null || userId == null) {
            return 0;
        }
        return logRevoked("user", tenantId, reason, revoke(Scope.USER, tenantId, userId, null, null,
                MobileDeviceRevokeReasons.of(reason), true, clock.instant()));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int revokeDevicesOfSession(UUID tenantId, UUID userId, UUID sessionId, SessionCloseReason reason) {
        if (tenantId == null || userId == null || sessionId == null) {
            return 0;
        }
        return logRevoked("session", tenantId, reason, revoke(Scope.USER_SESSION, tenantId, userId, null,
                sessionId, MobileDeviceRevokeReasons.of(reason), true, clock.instant()));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int revokeDevicesExceptSession(UUID tenantId, UUID userId, UUID keepSessionId, SessionCloseReason reason) {
        if (tenantId == null || userId == null || keepSessionId == null) {
            return 0;
        }
        return logRevoked("user-except-session", tenantId, reason, revoke(Scope.USER_EXCEPT_SESSION,
                tenantId, userId, null, keepSessionId, MobileDeviceRevokeReasons.of(reason), true, clock.instant()));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int revokeDevicesOfTenant(UUID tenantId, SessionCloseReason reason) {
        if (tenantId == null) {
            return 0;
        }
        return logRevoked("tenant", tenantId, reason, revoke(Scope.TENANT, tenantId, null, null, null,
                MobileDeviceRevokeReasons.of(reason), true, clock.instant()));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int revokeDevicesOfTenantMobileAppDisabled(UUID tenantId) {
        if (tenantId == null) {
            return 0;
        }
        RevokeResult r = revoke(Scope.TENANT, tenantId, null, null, null,
                MobileDeviceRevokeReasons.MOBILE_APP_DISABLED, true, clock.instant());
        log.info("[MobileDevice] Aplikacja mobilna wyłączona: tenant={}, revoked={}, switchedToWeb={}", tenantId,
                r.revoked(), r.switchedToWeb());
        return r.revoked();
    }

    @Override
    @Transactional
    public boolean hasActiveDeviceOnSession(UUID tenantId, UUID userId, UUID sessionId) {
        return isSessionBoundToActiveDevice(tenantId, userId, sessionId);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int revokeDevicesOfDeadSession(UUID tenantId, UUID userId, UUID sessionId) {
        if (tenantId == null || userId == null || sessionId == null) {
            return 0;
        }
        RevokeResult r = revoke(Scope.USER_SESSION_IF_DEAD, tenantId, userId, null, sessionId,
                MobileDeviceRevokeReasons.SESSION_ENDED, true, clock.instant());
        if (r.revoked() > 0) {
            log.info("[MobileDevice] Urządzenie unieważnione po odrzuconym refresh (martwa rodzina): tenant={}, "
                    + "userId={}", tenantId, userId);
        }
        return r.revoked();
    }

    private int logRevoked(String scope, UUID tenantId, SessionCloseReason reason, RevokeResult r) {
        if (r.revoked() > 0) {
            log.info("[MobileDevice] Unieważniono urządzenia: scope={}, tenant={}, reason={}, count={}, "
                    + "switchedToWeb={}", scope, tenantId, reason, r.revoked(), r.switchedToWeb());
        }
        return r.revoked();
    }

    // ------------------------------------------------------------------------------------------------------------
    // MobileDeviceRetention
    // ------------------------------------------------------------------------------------------------------------

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Result purgeTenant(UUID tenantId) {
        Instant now = clock.instant();
        int swept = revoke(Scope.TENANT_DEAD, tenantId, null, null, null,
                MobileDeviceRevokeReasons.SESSION_ENDED, true, now).revoked();
        int deleted = repository.deleteRevokedBefore(tenantId, now.minus(retention));
        return new Result(swept, deleted);
    }

    // ------------------------------------------------------------------------------------------------------------

    /**
     * Every revocation goes through here: the agents switched back to {@code WEB} by it (hooks, lazy sweeps, the
     * tenant flag, a shared phone, unregister, retention) get {@code VOICE_ENDPOINT_CHANGED} after the commit
     * (BE-353).
     */
    private RevokeResult revoke(Scope scope, UUID tenantId, UUID userId, UUID installationId, UUID sessionId,
                                String reason, boolean switchEndpoint, Instant now) {
        return revoke(scope, tenantId, userId, installationId, sessionId, reason, switchEndpoint, now, null);
    }

    /**
     * @param keepFamily refresh family that must NOT be touched by the family handling below (the family being
     *                   registered right now), or {@code null}
     */
    private RevokeResult revoke(Scope scope, UUID tenantId, UUID userId, UUID installationId, UUID sessionId,
                                String reason, boolean switchEndpoint, Instant now, UUID keepFamily) {
        // microseconds: what the column stores, so the event carries exactly voice_endpoint_changed_at
        Instant at = now.truncatedTo(ChronoUnit.MICROS);
        RevokeResult result = repository.revoke(scope, tenantId, userId, installationId, sessionId, reason,
                switchEndpoint, at);
        // BE-354 (review S1), same transaction: MOBILE_APP_DISABLED ends the phone's login (its refresh family is
        // revoked); every other reason leaves the family alive, but it falls back to the web TTL instead of keeping
        // the granted mobile one. Families that still have an ACTIVE device, and keepFamily, are left alone.
        if (!result.sessionIds().isEmpty()) {
            boolean endSession = MobileDeviceRevokeReasons.MOBILE_APP_DISABLED.equals(reason);
            int closed = repository.closeFamilies(tenantId, result.userIds(), result.sessionIds(), keepFamily,
                    endSession, now, now.plus(webSessionTtl));
            if (closed > 0) {
                log.info("[MobileDevice] Rodziny refresh po unieważnieniu urządzeń: tenant={}, reason={}, "
                        + "{}={}", tenantId, reason, endSession ? "revoked" : "demotedToWebTtl", closed);
            }
        }
        events.publish(tenantId, result.switchedUserIds(), VoiceEndpoint.WEB, at,
                VoiceEndpointEventPublisher.REASON_DEVICE_UNAVAILABLE);
        return result;
    }

    /** Native read on purpose, see {@link AgentMobileDeviceRepository#isMobileAppEnabled}. */
    private void requireMobileAppEnabled(UUID tenantId) {
        if (!repository.isMobileAppEnabled(tenantId)) {
            throw new MobileAccessDeniedException(Code.MOBILE_APP_DISABLED,
                    "Aplikacja mobilna nie jest włączona dla tego tenanta");
        }
    }

    /** The user is an active, not deleted AGENT of that tenant (tenant/user consistency). */
    private void requireActiveAgent(UUID tenantId, UUID userId) {
        String role = repository.findActiveUserRole(tenantId, userId)
                .orElseThrow(() -> new CrossTenantAccessException(userId, tenantId, null));
        if (!AGENT_ROLE.equals(role)) {
            throw new MobileAccessDeniedException(Code.MOBILE_ROLE_NOT_ALLOWED,
                    "Urządzenie mobilne mogą rejestrować tylko agenci");
        }
    }
}
