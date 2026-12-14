package com.contactcenter.domain.ivr;

import com.contactcenter.domain.contact.ContactHandoverData;
import com.contactcenter.domain.ivr.IvrEngineService.BotData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("BE-345: co z polaczenia widzi konsultant")
class BotHandoverDataTest {

    private static IvrNode bot(String id, List<String> variables, List<String> inputs) {
        return new IvrNode(id, IvrNodeType.VOICEBOT, null, null, List.of(), null, 0, 0, null, 0, 0, null, null,
                null, null, variables, inputs);
    }

    private static IvrSessionData session() {
        IvrSessionData session = new IvrSessionData("CA1", UUID.randomUUID(), "bot", UUID.randomUUID());
        session.setVariable("nip", "123");
        session.setVariable("segment", "  ");
        session.setVariable("pin", "4321");
        session.setVariable("bot_numer", "ze-zmiennej");
        session.rememberBotData("numer", "7");
        session.rememberBotData("reason", "wczesniej");
        session.rememberBotData("inne", "x");
        return session;
    }

    @Test
    @DisplayName("tylko zmienne zadeklarowane w wezlach VOICEBOT (wszystkich) plus reason i summary")
    void onlyDeclared() {
        IvrDefinition definition = new IvrDefinition(List.of(
                bot("a", List.of("numer"), List.of("nip")),
                bot("b", List.of("kwota"), List.of("segment", "brak"))), "a");

        ContactHandoverData data = BotHandoverData.collect(definition, session(),
                new BotData("", "podsumowanie", Map.of("KWOTA", "10", "sekret", "y")));

        assertThat(data.ivrVariables()).containsOnly(Map.entry("nip", "123"));
        assertThat(data.botVariables()).containsOnly(Map.entry("numer", "7"), Map.entry("kwota", "10"));
        assertThat(data.reason()).isEqualTo("wczesniej");
        assertThat(data.summary()).isEqualTo("podsumowanie");
        assertThat(data.toString()).doesNotContain("123", "podsumowanie");
    }

    @Test
    @DisplayName("drzewo bez wezla VOICEBOT: nic; utracona sesja: tylko dane biezacej sesji bota")
    void noBotNodeOrNoSession() {
        BotData latest = new BotData("r", "s", Map.of("numer", "9"));

        assertThat(BotHandoverData.collect(new IvrDefinition(List.of(), "a"), session(), latest).isEmpty()).isTrue();

        ContactHandoverData data = BotHandoverData.collect(
                new IvrDefinition(List.of(bot("a", List.of("numer"), List.of("nip"))), "a"), null, latest);
        assertThat(data.ivrVariables()).isEmpty();
        assertThat(data.botVariables()).containsOnly(Map.entry("numer", "9"));
        assertThat(data.reason()).isEqualTo("r");
    }
}
