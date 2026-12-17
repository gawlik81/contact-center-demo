package com.contactcenter.api.telemetry;

import com.contactcenter.api.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = FrontendLogController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("POST /api/logs - kontrakt walidacji")
class FrontendLogControllerMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({FrontendLogController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    @Autowired private MockMvc mockMvc;

    private int send(String json) throws Exception {
        return mockMvc.perform(post("/api/logs").contentType(MediaType.APPLICATION_JSON).content(json))
                .andReturn().getResponse().getStatus();
    }

    private static String entry(String level, String message, String logger, String stack, int ts) {
        return "{\"level\":\"" + level + "\",\"message\":\"" + message + "\",\"logger\":\"" + logger + "\""
                + (stack == null ? "" : ",\"stackTrace\":\"" + stack + "\"")
                + ",\"timestamp\":" + ts + "}";
    }

    @Test
    @DisplayName("poprawny batch -> 204")
    void validBatch() throws Exception {
        mockMvc.perform(post("/api/logs").contentType(MediaType.APPLICATION_JSON)
                        .content("[" + entry("ERROR", "boom", "GlobalErrorHandler", "Error: boom\\n at x", 1) + "]"))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("stackTrace > 5000 znakow -> 422 (cala paczka odrzucona) - frontend musi obcinac")
    void oversizedStackIs422() throws Exception {
        mockMvc.perform(post("/api/logs").contentType(MediaType.APPLICATION_JSON)
                        .content("[" + entry("ERROR", "boom", "G", "x".repeat(5001), 1) + "]"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors.stackTrace").exists());
    }

    @Test
    @DisplayName("stackTrace dokladnie 5000, message 2000, logger 255 -> 204 (granice wlacznie)")
    void limitsAreInclusive() throws Exception {
        mockMvc.perform(post("/api/logs").contentType(MediaType.APPLICATION_JSON)
                        .content("[" + entry("ERROR", "m".repeat(2000), "l".repeat(255), "x".repeat(5000), 1) + "]"))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("jeden nieprawidlowy wpis odrzuca cala paczke (dlatego frontend nie moze wysylac wpisow poza limitami)")
    void oneBadEntryRejectsWholeBatch() throws Exception {
        assertThat(send("[" + entry("INFO", "ok", "G", null, 1) + "," + entry("INFO", "x".repeat(2001), "G", null, 1) + "]"))
                .isEqualTo(422);
    }

    @Test
    @DisplayName("message > 2000, brak/pusty logger, pusty message -> 422 (BE-273); obiekt jako message, pojedynczy obiekt zamiast tablicy -> 400")
    void contractViolationsAreRejected() throws Exception {
        assertThat(send("[" + entry("ERROR", "x".repeat(2001), "G", null, 1) + "]")).isEqualTo(422);
        assertThat(send("[{\"level\":\"ERROR\",\"message\":\"m\",\"timestamp\":1}]")).isEqualTo(422);
        assertThat(send("[" + entry("ERROR", "m", "", null, 1) + "]")).isEqualTo(422);
        assertThat(send("[" + entry("ERROR", " ", "G", null, 1) + "]")).isEqualTo(422);
        assertThat(send("[{\"level\":\"ERROR\",\"message\":{\"a\":1},\"logger\":\"G\",\"timestamp\":1}]")).isEqualTo(400);
        assertThat(send(entry("ERROR", "m", "G", null, 1))).isEqualTo(400);
    }

    @Test
    @DisplayName("lagodne wejscia -> 204: pusta paczka, >20 wpisow (nadmiar ignorowany), null tenant/user, brak timestamp, message jako liczba, poziom malymi literami")
    void lenientInputsAre204() throws Exception {
        assertThat(send("[]")).isEqualTo(204);
        assertThat(send("[" + String.join(",", java.util.Collections.nCopies(21, entry("INFO", "m", "G", null, 1))) + "]"))
                .isEqualTo(204);
        assertThat(send("[{\"level\":\"error\",\"message\":\"m\",\"logger\":\"G\",\"tenantId\":null,\"userId\":null}]"))
                .isEqualTo(204);
        assertThat(send("[{\"level\":\"ERROR\",\"message\":42,\"logger\":\"G\",\"timestamp\":1}]")).isEqualTo(204);
    }
}
