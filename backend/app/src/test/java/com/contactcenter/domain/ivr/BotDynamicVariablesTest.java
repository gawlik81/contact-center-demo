package com.contactcenter.domain.ivr;

import com.contactcenter.domain.ivr.IvrEngineService.BotData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

@DisplayName("BE-340: zmienne dynamiczne sesji bota")
class BotDynamicVariablesTest {

    private static IvrNode bot(List<String> outputs, List<String> inputs) {
        return new IvrNode("bot", IvrNodeType.VOICEBOT, null, null, null, null, 0, 0, null, 0, 0, null, null, null,
                null, outputs, inputs);
    }

    private static IvrSessionData session() {
        return new IvrSessionData("CA1", UUID.randomUUID(), "bot", UUID.randomUUID());
    }

    @Test
    @DisplayName("bez deklaracji: tylko bot_reason i bot_summary, puste; nic z mapy sesji")
    void nothingDeclared() {
        IvrSessionData session = session();
        session.setVariable("numer", "1");

        assertThat(BotDynamicVariables.build(session, bot(null, null)))
                .containsExactly(entry("bot_reason", ""), entry("bot_summary", ""));
    }

    @Test
    @DisplayName("limity dlugosci: ivr_* i bot_<klucz> 200, reason i summary 500")
    void valueLimits() {
        IvrSessionData session = session();
        session.setVariable("numer", "n".repeat(300));
        IvrNode node = bot(List.of("k"), List.of("numer"));
        BotIvrVariables.apply(session, node,
                new BotData("r".repeat(600), "s".repeat(600), Map.of("k", "k".repeat(300))));

        Map<String, String> variables = BotDynamicVariables.build(session, node);

        assertThat(variables.get("ivr_numer")).hasSize(200);
        assertThat(variables.get("bot_k")).hasSize(200);
        assertThat(variables.get("bot_reason")).hasSize(500);
        assertThat(variables.get("bot_summary")).hasSize(500);
    }

    @Test
    @DisplayName("ponad 4 KB: ivr_* maja pierwszenstwo, reszta od konca listy pusta, nazwy zostaja")
    void totalLimit() {
        IvrSessionData session = session();
        List<String> inputs = IntStream.range(0, 20).mapToObj(i -> "v" + i).toList();
        inputs.forEach(name -> session.setVariable(name, "x".repeat(200)));
        IvrNode node = bot(List.of("k"), inputs);
        BotIvrVariables.apply(session, node, new BotData("r".repeat(95), "s".repeat(10), Map.of("k", "a")));

        Map<String, String> variables = BotDynamicVariables.build(session, node);

        // 20 * 200 = 4000 and the reason (95) fit; the summary does not, nor does anything after it
        assertThat(variables).hasSize(23).containsEntry("ivr_v19", "x".repeat(200))
                .containsEntry("bot_reason", "r".repeat(95)).containsEntry("bot_summary", "")
                .containsEntry("bot_k", "");
    }

    @Test
    @DisplayName("limit liczony w bajtach UTF-8")
    void totalLimitInBytes() {
        IvrSessionData session = session();
        List<String> inputs = IntStream.range(0, 11).mapToObj(i -> "v" + i).toList();
        inputs.forEach(name -> session.setVariable(name, "ą".repeat(200)));

        Map<String, String> variables = BotDynamicVariables.build(session, bot(null, inputs));

        assertThat(variables).containsEntry("ivr_v9", "ą".repeat(200)).containsEntry("ivr_v10", "");
    }

    @Test
    @DisplayName("dane z najnowszej sesji, ktora je ma, zostaja po starcie kolejnej i po serializacji sesji IVR")
    void newestSessionThatHasTheData() {
        IvrSessionData session = session();
        IvrNode node = bot(List.of("a", "b"), null);
        BotIvrVariables.apply(session, node, new BotData("pierwszy", "", Map.of("a", "1", "b", "2")));
        session.clearBotDataVariables();
        BotIvrVariables.apply(session, node, new BotData("", "drugi", Map.of("b", "3")));
        session.clearBotDataVariables();
        var mapper = com.contactcenter.infrastructure.json.JsonMappers.legacy();
        IvrSessionData restored = mapper.readValue(mapper.writeValueAsString(session), IvrSessionData.class);

        assertThat(BotDynamicVariables.build(restored, node)).containsExactly(entry("bot_reason", "pierwszy"),
                entry("bot_summary", "drugi"), entry("bot_a", "1"), entry("bot_b", "3"));
    }

    private static IvrNode set(String name, String value) {
        return new IvrNode("set-" + name, IvrNodeType.SET, null, null, null, null, 0, 0, name, 0, 0, null, value,
                null, null);
    }

    @Test
    @DisplayName("poufne: zadeklarowane ze wszystkich wezlow, to co je zasila przez SET i kopie; cykle sie koncza")
    void confidentialNames() {
        IvrDefinition definition = new IvrDefinition(List.of(
                bot(null, List.of("numer")), bot(null, List.of("b")),
                set("numer", "PL${posredni}"), set("posredni", "${raw}-${drugi}"), set("raw", "${numer}"),
                set("kopia", "${raw}"), set("kopia2", "${kopia}"),
                set("obca", "${inna}"), set("suma", "${obca}${kopia2}")), "bot");

        assertThat(BotDynamicVariables.confidentialNames(definition))
                .containsExactlyInAnyOrder("numer", "b", "posredni", "raw", "drugi", "kopia", "kopia2", "suma");
        assertThat(BotDynamicVariables.confidentialNames(
                new IvrDefinition(List.of(bot(null, null), set("a", "${b}")), "bot"))).isEmpty();
    }

    @Test
    @DisplayName("sesja IVR zapisana przed BE-340 (bez bot_memory) daje sie odczytac i ma puste dane bota")
    void sessionStoredBeforeTheChange() {
        String json = """
                {"call_id":"CA1","ivr_id":"6f0d0c3e-0000-4000-8000-000000000001","current_node_id":"bot",
                 "tenant_id":"6f0d0c3e-0000-4000-8000-000000000002","retry_count":0,
                 "collecting_dtmf_for_node_id":null,"dtmf_buffer":"","variables":{"numer":"1","bot_a":"x"},
                 "contact_id":null,"twiml_mode":true,"voicebot_visits":1,"bot_sessions_used":1,
                 "bot_reentry_needs_input":false,"bot_escalated":false,"bot_queue_id":null,
                 "bot_data_variables":["bot_a"],"bot_derived_variables":[]}""";

        IvrSessionData session = com.contactcenter.infrastructure.json.JsonMappers.legacy()
                .readValue(json, IvrSessionData.class);

        assertThat(BotDynamicVariables.build(session, bot(List.of("a"), List.of("numer"))))
                .containsExactly(entry("ivr_numer", "1"), entry("bot_reason", ""), entry("bot_summary", ""),
                        entry("bot_a", ""));
        BotIvrVariables.apply(session, bot(List.of("a"), null), new BotData("", "", Map.of("a", "2")));
        assertThat(session.rememberedBotData("a")).isEqualTo("2");
    }
}
