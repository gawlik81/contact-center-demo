package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.exception.AgentLockTimeoutException;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService.VoiceEndpointState;
import com.contactcenter.domain.mobiledevice.VoiceEndpointConflictException.Code;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("AgentVoiceEndpointServiceImpl (BE-353): reguły i kolejność blokad bez bazy")
class AgentVoiceEndpointServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00.123456789Z");
    private static final Instant NOW_MICROS = Instant.parse("2026-12-23T10:00:00.123456Z");
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID DEVICE = UUID.randomUUID();

    private VoiceEndpointRepository voice;
    private AgentMobileDeviceRepository devices;
    private MobileDeviceService mobile;
    private VoiceEndpointEventPublisher events;
    private AgentVoiceEndpointServiceImpl service;

    @BeforeEach
    void setUp() {
        voice = mock(VoiceEndpointRepository.class);
        devices = mock(AgentMobileDeviceRepository.class);
        mobile = mock(MobileDeviceService.class);
        events = mock(VoiceEndpointEventPublisher.class);
        service = new AgentVoiceEndpointServiceImpl(voice, devices, mobile, events,
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(voice.find(TENANT, USER)).thenReturn(Optional.of(new VoiceEndpointRepository.Row(VoiceEndpoint.WEB, null)));
    }

    private MobileDeviceView device() {
        return new MobileDeviceView(DEVICE, USER, UUID.randomUUID(), "ANDROID", "agent_x_y", UUID.randomUUID(), "1",
                "14", "P", NOW, NOW);
    }

    @Test
    @DisplayName("MOBILE: kolejność blokad = agent -> przypisanie -> żywość urządzenia -> wiersz -> zapis; zdarzenie USER_SELECTED")
    void lockOrderAndEvent() {
        when(mobile.findActiveDevice(TENANT, USER)).thenReturn(Optional.of(device()));
        when(devices.lockLiveDevice(TENANT, USER, DEVICE, NOW_MICROS)).thenReturn(true);
        when(voice.update(TENANT, USER, VoiceEndpoint.MOBILE, NOW_MICROS)).thenReturn(true);

        VoiceEndpointState state = service.switchTo(TENANT, USER, VoiceEndpoint.MOBILE);

        assertThat(state.endpoint()).isEqualTo(VoiceEndpoint.MOBILE);
        assertThat(state.changedAt()).isEqualTo(NOW_MICROS);
        InOrder order = inOrder(devices, voice, mobile);
        order.verify(voice).lockAgentBounded(TENANT, USER);
        order.verify(voice).hasVoiceLoadUnderLock(TENANT, USER);
        order.verify(mobile).findActiveDevice(TENANT, USER);
        order.verify(devices).lockLiveDevice(TENANT, USER, DEVICE, NOW_MICROS);
        order.verify(voice).update(TENANT, USER, VoiceEndpoint.MOBILE, NOW_MICROS);
        verify(events).publish(TENANT, List.of(USER), VoiceEndpoint.MOBILE, NOW_MICROS, "USER_SELECTED");
    }

    @Test
    @DisplayName("MOBILE bez żywego urządzenia albo gdy wiersz przestał być żywy przy blokadzie: NO_ACTIVE_DEVICE, bez zapisu")
    void noDevice() {
        when(mobile.findActiveDevice(TENANT, USER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.switchTo(TENANT, USER, VoiceEndpoint.MOBILE))
                .isInstanceOfSatisfying(VoiceEndpointConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.NO_ACTIVE_DEVICE));

        when(mobile.findActiveDevice(TENANT, USER)).thenReturn(Optional.of(device()));
        when(devices.lockLiveDevice(any(), any(), any(), any())).thenReturn(false);
        assertThatThrownBy(() -> service.switchTo(TENANT, USER, VoiceEndpoint.MOBILE))
                .isInstanceOfSatisfying(VoiceEndpointConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.NO_ACTIVE_DEVICE));
        verify(voice, never()).update(any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("rozmowa w toku: CALL_IN_PROGRESS, bez zapisu i zdarzenia")
    void callInProgress() {
        when(mobile.findActiveDevice(TENANT, USER)).thenReturn(Optional.of(device()));
        when(devices.lockLiveDevice(any(), any(), any(), any())).thenReturn(true);
        when(voice.hasVoiceLoadUnderLock(TENANT, USER)).thenReturn(true);

        assertThatThrownBy(() -> service.switchTo(TENANT, USER, VoiceEndpoint.MOBILE))
                .isInstanceOfSatisfying(VoiceEndpointConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.CALL_IN_PROGRESS));
        verify(voice, never()).update(any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("WEB -> WEB: bez blokady przypisania, zapisu i zdarzenia")
    void webToWebIsNoOp() {
        VoiceEndpointState state = service.switchTo(TENANT, USER, VoiceEndpoint.WEB);

        assertThat(state.endpoint()).isEqualTo(VoiceEndpoint.WEB);
        verify(voice, never()).hasVoiceLoadUnderLock(any(), any());
        verify(voice, never()).update(any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("zajęta blokada przypisania: wyjątek 503 przechodzi dalej, nic nie zapisane")
    void lockTimeoutPropagates() {
        when(voice.hasVoiceLoadUnderLock(TENANT, USER)).thenThrow(new AgentLockTimeoutException("busy"));

        assertThatThrownBy(() -> service.switchTo(TENANT, USER, VoiceEndpoint.MOBILE))
                .isInstanceOf(AgentLockTimeoutException.class);
        verify(voice, never()).update(any(), any(), any(), any());
    }

    @Test
    @DisplayName("M1: GET przy kolumnie MOBILE blokuje agenta PRZED sprawdzeniem żywości (sprzątanie), WEB bez blokady")
    void getLocksBeforeLivenessWhenMobile() {
        when(voice.find(TENANT, USER)).thenReturn(
                Optional.of(new VoiceEndpointRepository.Row(VoiceEndpoint.MOBILE, NOW_MICROS)));
        when(mobile.findActiveDevice(TENANT, USER)).thenReturn(Optional.of(device()));

        VoiceEndpointState state = service.get(TENANT, USER);

        assertThat(state.endpoint()).isEqualTo(VoiceEndpoint.MOBILE);
        InOrder order = inOrder(voice, mobile);
        order.verify(voice).lockAgentBounded(TENANT, USER);
        order.verify(mobile).findActiveDevice(TENANT, USER);

        // WEB row: lock free
        when(voice.find(TENANT, USER)).thenReturn(Optional.of(new VoiceEndpointRepository.Row(VoiceEndpoint.WEB, null)));
        org.mockito.Mockito.clearInvocations(voice);
        service.get(TENANT, USER);
        verify(voice, never()).lockAgentBounded(any(), any());
    }

    @Test
    @DisplayName("GET: zajęta blokada rejestru = wyjątek 503 przed jakimkolwiek sprzątaniem")
    void getLockTimeoutBeforeSweep() {
        when(voice.find(TENANT, USER)).thenReturn(
                Optional.of(new VoiceEndpointRepository.Row(VoiceEndpoint.MOBILE, NOW_MICROS)));
        org.mockito.Mockito.doThrow(new AgentLockTimeoutException("busy")).when(voice).lockAgentBounded(TENANT, USER);

        assertThatThrownBy(() -> service.get(TENANT, USER)).isInstanceOf(AgentLockTimeoutException.class);
        verifyNoInteractions(mobile);
    }

    @Test
    @DisplayName("null jako cel i nieznany użytkownik są odrzucane przed jakąkolwiek blokadą")
    void guards() {
        assertThatThrownBy(() -> service.switchTo(TENANT, USER, null)).isInstanceOf(NullPointerException.class);
        UUID stranger = UUID.randomUUID();
        when(voice.find(TENANT, stranger)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.switchTo(TENANT, stranger, VoiceEndpoint.WEB))
                .isInstanceOf(com.contactcenter.domain.exception.CrossTenantAccessException.class);
        verify(voice, never()).lockAgentBounded(any(), any());
    }
}
