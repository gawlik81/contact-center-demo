package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.mobiledevice.AgentMobileDeviceRepository.RevokeResult;
import com.contactcenter.domain.mobiledevice.AgentMobileDeviceRepository.Scope;
import com.contactcenter.domain.websocket.SessionCloseReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("MobileDeviceServiceImpl (BE-350): reguły bez bazy")
class MobileDeviceServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID INSTALLATION = UUID.randomUUID();
    private static final UUID SID = UUID.randomUUID();

    private AgentMobileDeviceRepository repository;
    private VoiceEndpointEventPublisher events;
    private MobileDeviceServiceImpl service;

    @BeforeEach
    void setUp() {
        repository = mock(AgentMobileDeviceRepository.class);
        events = mock(VoiceEndpointEventPublisher.class);
        service = new MobileDeviceServiceImpl(repository, events, Duration.ofSeconds(60), Duration.ofDays(90),
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(repository.isMobileAppEnabled(TENANT)).thenReturn(true);
        when(repository.findActiveUserRole(TENANT, USER)).thenReturn(Optional.of("AGENT"));
        when(repository.isFamilyLive(USER, SID, NOW)).thenReturn(true);
        when(repository.revoke(any(), any(), any(), any(), any(), any(), anyBoolean(), any()))
                .thenReturn(RevokeResult.NONE);
    }

    private RegisterMobileDeviceCommand command(String platform, UUID sid) {
        return new RegisterMobileDeviceCommand(TENANT, USER, INSTALLATION, platform, sid, "1.0", "14", "Pixel");
    }

    @Test
    @DisplayName("last_seen_at: próg zapisu = teraz - 60 s (konfigurowalny), liczony z zegara")
    void touchLastSeenUsesConfiguredThreshold() {
        when(repository.touchLastSeen(TENANT, USER, INSTALLATION, NOW, NOW.minusSeconds(60))).thenReturn(true);

        assertThat(service.touchLastSeen(TENANT, USER, INSTALLATION)).isTrue();

        MobileDeviceServiceImpl every10s = new MobileDeviceServiceImpl(repository, events, Duration.ofSeconds(10),
                Duration.ofDays(90), Clock.fixed(NOW, ZoneOffset.UTC));
        every10s.touchLastSeen(TENANT, USER, INSTALLATION);
        verify(repository).touchLastSeen(TENANT, USER, INSTALLATION, NOW, NOW.minusSeconds(10));
    }

    @Test
    @DisplayName("last_seen_at na encji: nie nadpisywane częściej niż co próg, nadpisywane po progu")
    void entityLastSeenThrottle() {
        AgentMobileDevice d = AgentMobileDevice.register(TENANT, USER, INSTALLATION, "ANDROID", SID, "1", "14", "P",
                NOW.minusSeconds(30));
        d.refresh("ANDROID", SID, "1", "14", "P", NOW, NOW.minusSeconds(60));
        assertThat(d.getLastSeenAt()).isEqualTo(NOW.minusSeconds(30));   // 30 s < 60 s: bez zapisu

        d.refresh("ANDROID", SID, "1", "14", "P", NOW.plusSeconds(40), NOW.minusSeconds(20));
        assertThat(d.getLastSeenAt()).isEqualTo(NOW.plusSeconds(40));    // starsze niż próg: zapis
    }

    @Test
    @DisplayName("reaktywacja zwalnia revoked_at/revoke_reason i zachowuje identity oraz id wiersza")
    void reactivationKeepsRowAndIdentity() throws Exception {
        AgentMobileDevice d = AgentMobileDevice.register(TENANT, USER, INSTALLATION, "ANDROID", SID, "1", "14", "P",
                NOW.minusSeconds(600));
        UUID id = d.getId();
        String identity = d.getVoiceIdentity();
        var revokedAt = AgentMobileDevice.class.getDeclaredField("revokedAt");
        var reason = AgentMobileDevice.class.getDeclaredField("revokeReason");
        revokedAt.setAccessible(true);
        reason.setAccessible(true);
        revokedAt.set(d, NOW.minusSeconds(300));
        reason.set(d, "LOGOUT");

        UUID newSid = UUID.randomUUID();
        d.refresh("ANDROID", newSid, "2", "15", "P2", NOW, NOW.minusSeconds(60));

        assertThat(d.getId()).isEqualTo(id);
        assertThat(d.getVoiceIdentity()).isEqualTo(identity);
        assertThat(d.getRevokedAt()).isNull();
        assertThat(d.getRevokeReason()).isNull();
        assertThat(d.getAuthSessionId()).isEqualTo(newSid);
        assertThat(d.getRegisteredAt()).isEqualTo(NOW);
        assertThat(d.getLastSeenAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("platforma inna niż ANDROID: 422 (BusinessValidationException), bez dotykania bazy")
    void unsupportedPlatform() {
        assertThatThrownBy(() -> service.register(command("IOS", SID))).isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> service.register(command(null, SID))).isInstanceOf(BusinessValidationException.class);
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("token bez sid: 422, bez zapisu")
    void missingSessionId() {
        assertThatThrownBy(() -> service.register(command("ANDROID", null)))
                .isInstanceOf(BusinessValidationException.class);
        verify(repository, never()).insert(any(), any());
    }

    @Test
    @DisplayName("tenant bez mobile_app_enabled: AccessDenied (403), bez zapisu")
    void tenantWithoutFlag() {
        when(repository.isMobileAppEnabled(TENANT)).thenReturn(false);

        assertThatThrownBy(() -> service.register(command("ANDROID", SID)))
                .isInstanceOf(AccessDeniedException.class)
                .isInstanceOfSatisfying(com.contactcenter.domain.exception.MobileAccessDeniedException.class,
                        e -> assertThat(e.getCode()).isEqualTo(
                                com.contactcenter.domain.exception.MobileAccessDeniedException.Code.MOBILE_APP_DISABLED));
        verify(repository, never()).insert(any(), any());
        verify(repository, never()).revoke(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    }

    @Test
    @DisplayName("unregister działa także przy wyłączonej aplikacji mobilnej (M2), ale tylko dla aktywnego agenta")
    void unregisterDoesNotNeedTheFlag() {
        when(repository.isMobileAppEnabled(TENANT)).thenReturn(false);

        service.unregister(TENANT, USER, INSTALLATION);

        verify(repository, never()).isMobileAppEnabled(any());
        verify(repository).revoke(eq(Scope.USER_INSTALLATION), eq(TENANT), eq(USER), eq(INSTALLATION), eq(null),
                eq(MobileDeviceRevokeReasons.UNREGISTERED), eq(true), eq(NOW));

        when(repository.findActiveUserRole(TENANT, USER)).thenReturn(Optional.of("SUPERVISOR"));
        assertThatThrownBy(() -> service.unregister(TENANT, USER, INSTALLATION))
                .isInstanceOf(AccessDeniedException.class);
        when(repository.findActiveUserRole(TENANT, USER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.unregister(TENANT, USER, INSTALLATION))
                .isInstanceOf(CrossTenantAccessException.class);
    }

    @Test
    @DisplayName("rejestracja martwej rodziny: 409 (ConflictException), bez unieważniania poprzedniego urządzenia")
    void deadFamilyIsRefused() {
        when(repository.isFamilyLive(USER, SID, NOW)).thenReturn(false);

        assertThatThrownBy(() -> service.register(command("ANDROID", SID)))
                .isInstanceOf(com.contactcenter.domain.exception.ConflictException.class);
        verify(repository, never()).insert(any(), any());
        verify(repository, never()).revoke(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    }

    @Test
    @DisplayName("findActiveDevice bez aktywnego wiersza: tylko odczyty, zero zapisu (bezpieczne w readOnly)")
    void findActiveDeviceWithoutRowDoesNotWrite() {
        when(repository.findLiveActiveByUser(TENANT, USER, NOW)).thenReturn(Optional.empty());
        when(repository.existsActiveByUser(TENANT, USER)).thenReturn(false);

        assertThat(service.findActiveDevice(TENANT, USER)).isEmpty();

        verify(repository, never()).revoke(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    }

    @Test
    @DisplayName("findLiveDevices: limit poza 1..1000 jest odrzucany")
    void liveDevicesPageSizeIsBounded() {
        assertThatThrownBy(() -> service.findLiveDevices(TENANT, null, 0))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> service.findLiveDevices(TENANT, null, 1001))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    @DisplayName("użytkownik spoza tenanta (niezgodność user/tenant): CrossTenantAccessException, bez zapisu")
    void userOfAnotherTenant() {
        when(repository.findActiveUserRole(TENANT, USER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.register(command("ANDROID", SID)))
                .isInstanceOf(CrossTenantAccessException.class);
        verify(repository, never()).insert(any(), any());
    }

    @Test
    @DisplayName("rola inna niż AGENT: AccessDenied")
    void nonAgentRole() {
        when(repository.findActiveUserRole(TENANT, USER)).thenReturn(Optional.of("SUPERVISOR"));
        assertThatThrownBy(() -> service.register(command("ANDROID", SID)))
                .isInstanceOf(AccessDeniedException.class)
                .isInstanceOfSatisfying(com.contactcenter.domain.exception.MobileAccessDeniedException.class,
                        e -> assertThat(e.getCode()).isEqualTo(
                                com.contactcenter.domain.exception.MobileAccessDeniedException.Code.MOBILE_ROLE_NOT_ALLOWED));
    }

    @Test
    @DisplayName("wyrejestrowanie jest ograniczone do własnego użytkownika (zakres USER_INSTALLATION z id wywołującego)")
    void unregisterScopedToCaller() {
        service.unregister(TENANT, USER, INSTALLATION);

        verify(repository).revoke(eq(Scope.USER_INSTALLATION), eq(TENANT), eq(USER), eq(INSTALLATION), eq(null),
                eq(MobileDeviceRevokeReasons.UNREGISTERED), eq(true), eq(NOW));
    }

    @Test
    @DisplayName("hooki: brak tenanta (SUPER_ADMIN) lub id to no-op")
    void hooksIgnoreMissingIds() {
        assertThat(service.revokeDevicesOfUser(null, USER, SessionCloseReason.LOGOUT)).isZero();
        assertThat(service.revokeDevicesOfUser(TENANT, null, SessionCloseReason.LOGOUT)).isZero();
        assertThat(service.revokeDevicesOfSession(TENANT, USER, null, SessionCloseReason.LOGOUT)).isZero();
        assertThat(service.revokeDevicesExceptSession(TENANT, USER, null, SessionCloseReason.PASSWORD_CHANGED)).isZero();
        assertThat(service.revokeDevicesOfTenant(null, SessionCloseReason.TENANT_DEACTIVATED)).isZero();
        assertThat(service.revokeDevicesOfDeadSession(TENANT, USER, null)).isZero();
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("konfiguracja: ujemny interwał last_seen i niedodatnia retencja są odrzucane")
    void invalidConfiguration() {
        assertThatThrownBy(() -> new MobileDeviceServiceImpl(repository, events, Duration.ofSeconds(-1), Duration.ofDays(90), Duration.ofDays(30), Duration.ofDays(7), Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new MobileDeviceServiceImpl(repository, events, Duration.ofSeconds(60), Duration.ZERO, Duration.ofDays(30), Duration.ofDays(7), Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class);
    }
}
