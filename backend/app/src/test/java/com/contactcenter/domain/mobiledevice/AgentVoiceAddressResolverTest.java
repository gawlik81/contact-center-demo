package com.contactcenter.domain.mobiledevice;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("AgentVoiceAddressResolver (BE-355)")
class AgentVoiceAddressResolverTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID USER = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
    private static final UUID INSTALLATION = UUID.fromString("89abcdef-0123-4567-89ab-cdef01234567");
    private static final String MOBILE_IDENTITY = "agent_0123456789abcdef0123456789abcdef_89abcdef";

    private final VoiceEndpointRepository voiceRepository = mock(VoiceEndpointRepository.class);
    private final MobileDeviceService devices = mock(MobileDeviceService.class);
    private final AgentVoiceAddressResolver resolver = new AgentVoiceAddressResolver(voiceRepository, devices);

    private void endpoint(VoiceEndpoint e) {
        when(voiceRepository.find(TENANT, USER))
                .thenReturn(Optional.of(new VoiceEndpointRepository.Row(e, Instant.parse("2026-12-27T10:00:00Z"))));
    }

    private static MobileDeviceView device(String identity) {
        return new MobileDeviceView(UUID.randomUUID(), USER, INSTALLATION, "ANDROID", identity, UUID.randomUUID(),
                "1", "14", "Fake", Instant.parse("2026-12-27T09:00:00Z"), null);
    }

    @Test
    @DisplayName("WEB: agent-{userId}, bez zapytania o urządzenie")
    void web() {
        endpoint(VoiceEndpoint.WEB);

        AgentVoiceAddress a = resolver.resolve(TENANT, USER).orElseThrow();

        assertThat(a.identity()).isEqualTo("agent-" + USER);
        assertThat(a.dialTarget()).isEqualTo("client:agent-" + USER);
        assertThat(a.channel()).isEqualTo(VoiceEndpoint.WEB);
        verify(devices, never()).findActiveDevice(any(), any());
    }

    @Test
    @DisplayName("agent bez wiersza voice_endpoint (nieaktywny/nie-agent): jak dotąd adres WEB")
    void unknownAgentKeepsWeb() {
        when(voiceRepository.find(TENANT, USER)).thenReturn(Optional.empty());

        assertThat(resolver.resolve(TENANT, USER).orElseThrow().identity()).isEqualTo("agent-" + USER);
    }

    @Test
    @DisplayName("MOBILE z żywym urządzeniem: identity tego urządzenia")
    void mobileLive() {
        endpoint(VoiceEndpoint.MOBILE);
        when(devices.findActiveDevice(TENANT, USER)).thenReturn(Optional.of(device(MOBILE_IDENTITY)));

        AgentVoiceAddress a = resolver.resolve(TENANT, USER).orElseThrow();

        assertThat(a.identity()).isEqualTo(MOBILE_IDENTITY);
        assertThat(a.channel()).isEqualTo(VoiceEndpoint.MOBILE);
    }

    @Test
    @DisplayName("MOBILE bez żywego urządzenia (unieważnione, token Voice jeszcze ważny): brak celu, NIE WEB")
    void mobileWithoutLiveDeviceHasNoTarget() {
        endpoint(VoiceEndpoint.MOBILE);
        when(devices.findActiveDevice(TENANT, USER)).thenReturn(Optional.empty());

        assertThat(resolver.resolve(TENANT, USER)).isEmpty();
    }

    @Test
    @DisplayName("dwa urządzenia (jedno unieważnione): adres dotyczy wyłącznie aktywnego")
    void twoDevicesOnlyActiveOne() {
        endpoint(VoiceEndpoint.MOBILE);
        String active = "agent_0123456789abcdef0123456789abcdef_11111111";
        // findActiveDevice is the one source of liveness: the revoked row (..._89abcdef) is never returned by it
        when(devices.findActiveDevice(TENANT, USER)).thenReturn(Optional.of(device(active)));

        assertThat(resolver.resolve(TENANT, USER).orElseThrow().identity()).isEqualTo(active)
                .isNotEqualTo(MOBILE_IDENTITY);
        verify(devices, never()).findActiveDevice(any(), any(), any());
    }

    @Test
    @DisplayName("identity urządzenia innego agenta lub zepsuta: brak celu (nigdy nie dzwonimy w ciemno)")
    void foreignOrCorruptedIdentityHasNoTarget() {
        endpoint(VoiceEndpoint.MOBILE);
        when(devices.findActiveDevice(TENANT, USER))
                .thenReturn(Optional.of(device("agent_ffffffffffffffffffffffffffffffff_89abcdef")));
        assertThat(resolver.resolve(TENANT, USER)).isEmpty();

        when(devices.findActiveDevice(TENANT, USER)).thenReturn(Optional.of(device("garbage")));
        assertThat(resolver.resolve(TENANT, USER)).isEmpty();
    }

    @Test
    @DisplayName("parsowanie: oba formaty (z i bez client:) dają ten sam userId")
    void parseBothFormats() {
        assertThat(AgentVoiceAddressResolver.parseUserId("agent-" + USER)).contains(USER);
        assertThat(AgentVoiceAddressResolver.parseUserId("client:agent-" + USER)).contains(USER);
        assertThat(AgentVoiceAddressResolver.parseUserId(MOBILE_IDENTITY)).contains(USER);
        assertThat(AgentVoiceAddressResolver.parseUserId("client:" + MOBILE_IDENTITY)).contains(USER);
        assertThat(AgentVoiceAddressResolver.parseUserId(MobileVoiceIdentity.generate(USER, INSTALLATION)))
                .contains(USER);
        assertThat(AgentVoiceAddressResolver.parse(MOBILE_IDENTITY).orElseThrow().channel())
                .isEqualTo(VoiceEndpoint.MOBILE);
        assertThat(AgentVoiceAddressResolver.parse("agent-" + USER).orElseThrow().channel())
                .isEqualTo(VoiceEndpoint.WEB);
    }

    @Test
    @DisplayName("parsowanie niepoprawnego formatu: pusty wynik, nigdy wyjątek")
    void parseInvalidIsEmpty() {
        String[] bad = {null, "", "client:", "+48000000000", "agent-", "agent-not-a-uuid", "agent-1-1-1-1-1",
                "agent_", "agent_0123_89abcdef", "agent_0123456789abcdef0123456789abcdef",
                "agent_0123456789abcdef0123456789abcdef_89abcde",
                "agent_0123456789abcdef0123456789abcdeg_89abcdef",
                "agent_0123456789abcdef0123456789abcdef_89abcdef_x", "xagent-" + USER};
        for (String s : bad) {
            assertThat(AgentVoiceAddressResolver.parseUserId(s)).as("input: %s", s).isEmpty();
        }
    }

    @Test
    @DisplayName("cel klienta vs numer: pomocnicze do TwiML <Client>")
    void clientTargetHelpers() {
        assertThat(AgentVoiceAddressResolver.isClientTarget("client:" + MOBILE_IDENTITY)).isTrue();
        assertThat(AgentVoiceAddressResolver.isClientTarget("+48000000000")).isFalse();
        assertThat(AgentVoiceAddressResolver.isClientTarget(null)).isFalse();
        assertThat(AgentVoiceAddressResolver.clientIdentityOf("client:" + MOBILE_IDENTITY)).isEqualTo(MOBILE_IDENTITY);
        assertThat(AgentVoiceAddressResolver.clientIdentityOf("+48000000000")).isEqualTo("+48000000000");
    }
}
