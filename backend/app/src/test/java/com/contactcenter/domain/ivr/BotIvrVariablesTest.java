package com.contactcenter.domain.ivr;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("IVR - deklaracja bot_variables (BE-337)")
class BotIvrVariablesTest {

    private static IvrDefinition definition(List<String> declared, String operator, String compare) {
        return new IvrDefinition(List.of(new IvrNode("bot", IvrNodeType.VOICEBOT, null, null, null, null, 0, 0,
                null, 0, 0, null, null, operator, compare, declared)), "bot");
    }

    private static String error(List<String> declared) {
        IvrDefinitionValidationException e = catchThrowableOfType(IvrDefinitionValidationException.class,
                () -> BotIvrVariables.validate(definition(declared, null, null)));
        return e.getErrors().get("nodes.bot.bot_variables");
    }

    @Test
    @DisplayName("poprawne i brakujace deklaracje przechodza")
    void valid() {
        assertThatCode(() -> {
            BotIvrVariables.validate(definition(null, null, null));
            BotIvrVariables.validate(definition(List.of(), null, null));
            BotIvrVariables.validate(definition(List.of("numer_zamowienia", "a".repeat(40)), null, null));
            BotIvrVariables.validate(definition(
                    IntStream.range(0, 20).mapToObj(i -> "k" + i).toList(), "MATCHES_REGEX", "[0-9]+"));
        }).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("format, limit, nazwy zarezerwowane, duplikaty")
    void invalid() {
        for (List<String> keys : List.of(List.of("Numer"), List.of("a-b"), List.of(""), List.of("a".repeat(41)),
                Arrays.asList((String) null))) {
            assertThat(error(keys)).as("%s", keys).contains("a-z");
        }
        assertThat(error(IntStream.range(0, 21).mapToObj(i -> "k" + i).toList())).contains("20");
        assertThat(error(List.of("reason"))).contains("zarezerwowane");
        assertThat(error(List.of("summary"))).contains("zarezerwowane");
        assertThat(error(List.of("a", "a"))).contains("powtarza");
    }

    @Test
    @DisplayName("bot_* nie moze byc wzorcem MATCHES_REGEX")
    void botDataAsRegex() {
        IvrDefinitionValidationException e = catchThrowableOfType(IvrDefinitionValidationException.class,
                () -> BotIvrVariables.validate(definition(null, "MATCHES_REGEX", "^${bot_numer}$")));

        assertThat(e.getErrors()).containsOnlyKeys("nodes.bot.compare_value");
    }

    @Test
    @DisplayName("JSON: pole bot_variables zachowane; drzewo bez pola nie dostaje go przy zapisie")
    void json() {
        JsonMapper mapper = JsonMapper.builder().build();
        IvrDefinition declared = definition(List.of("numer"), null, null);

        String json = mapper.writeValueAsString(declared);

        assertThat(json).contains("\"bot_variables\":[\"numer\"]");
        assertThat(mapper.readValue(json, IvrDefinition.class)).isEqualTo(declared);
        assertThat(mapper.writeValueAsString(definition(null, null, null))).doesNotContain("bot_variables");
    }
}
