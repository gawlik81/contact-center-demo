package com.contactcenter.api.contact;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Segment;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Source;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Speaker;
import com.contactcenter.domain.campaign.ScheduledCallbackService;
import com.contactcenter.domain.contact.AiSummaryService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.disposition.CustomDispositionService;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.exception.TranscriptAccessDeniedException;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.JwtAuthFilter;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.JwtParser.JwtClaims;
import com.contactcenter.security.PasswordEncoderConfig;
import com.contactcenter.security.SecurityConfig;
import com.contactcenter.security.TenantContext;
import com.contactcenter.security.TenantFilter;
import com.contactcenter.security.TokenBlacklistService;
import com.contactcenter.security.TokenRevocationService;
import com.contactcenter.security.UnauthorizedEntryPoint;
import com.contactcenter.security.UnauthorizedMetrics;
import com.contactcenter.security.UserDetailsServiceImpl;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real security chain (SecurityConfig, JwtAuthFilter, TenantFilter); only the token parser and services are mocks. */
@WebMvcTest(controllers = ContactController.class)
@Import({ContactController.class, GlobalExceptionHandler.class, SecurityConfig.class, PasswordEncoderConfig.class,
        JwtAuthFilter.class, TenantFilter.class, UserDetailsServiceImpl.class, UnauthorizedEntryPoint.class})
@TestPropertySource(properties = "spring.jackson.default-property-inclusion=non_null")
@DisplayName("GET /api/contacts/{id}/transcriptions - MockMvc (BE-313)")
class ContactControllerTranscriptionsMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class MinimalBootConfig {
    }

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID CONTACT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String URL = "/api/contacts/" + CONTACT + "/transcriptions";

    @Autowired private MockMvc mockMvc;

    @MockitoBean private UnauthorizedMetrics unauthorizedMetrics;
    @MockitoBean private JwtParser jwtParser;
    @MockitoBean private TokenBlacklistService tokenBlacklistService;
    @MockitoBean private TokenRevocationService tokenRevocationService;
    @MockitoBean private TenantStatusGate tenantStatusGate;
    @MockitoBean private UserService userService;
    @MockitoBean private UserDetailsServiceImpl userDetailsService;
    @MockitoBean private ContactService contactService;
    @MockitoBean private ScheduledCallbackService scheduledCallbackService;
    @MockitoBean private AiSummaryService aiSummaryService;
    @MockitoBean private CustomDispositionService customDispositionService;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private ResultActions getAs(String role, String url) throws Exception {
        Instant issued = Instant.now();
        when(jwtParser.parse("tok")).thenReturn(new JwtClaims(TENANT, USER, role, "u@example.com",
                issued.plusSeconds(900), issued, UUID.randomUUID()));
        when(tokenBlacklistService.blacklistKey("tok")).thenReturn("bl:tok");
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(
                new User("u@example.com", "x", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        return mockMvc.perform(get(url).header("Authorization", "Bearer tok"));
    }

    @Test
    @DisplayName("200: dokładny kontrakt JSON, speaker i language null są obecne")
    void contract() throws Exception {
        UUID bot = UUID.randomUUID();
        UUID recording = UUID.randomUUID();
        when(contactService.getTranscriptions(CONTACT, TENANT, USER, true)).thenReturn(List.of(
                new ContactTranscriptionResponse(bot, Source.VOICEBOT, "pl", List.of(
                        new Segment(Speaker.BOT, "Dzień dobry"), new Segment(Speaker.CUSTOMER, "Chcę"))),
                new ContactTranscriptionResponse(recording, Source.RECORDING, null,
                        List.of(new Segment(null, "cała treść")))));

        getAs("AGENT", URL).andExpect(status().isOk()).andExpect(content().json("""
                [
                  {"transcriptionId":"%s","source":"VOICEBOT","language":"pl",
                   "segments":[{"speaker":"BOT","text":"Dzień dobry"},{"speaker":"CUSTOMER","text":"Chcę"}]},
                  {"transcriptionId":"%s","source":"RECORDING","language":null,
                   "segments":[{"speaker":null,"text":"cała treść"}]}
                ]
                """.formatted(bot, recording), org.springframework.test.json.JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @CsvSource({"AGENT,true", "SUPERVISOR,false", "ADMIN,false"})
    @DisplayName("200 z pustą tablicą; isAgent tylko dla AGENT; tenant i użytkownik z tokenu")
    void roles(String role, boolean isAgent) throws Exception {
        getAs(role, URL).andExpect(status().isOk()).andExpect(content().json("[]"))
                // Transcripts are personal data: no browser or proxy may keep them.
                .andExpect(header().string("Cache-Control", containsString("no-store")));

        verify(contactService).getTranscriptions(CONTACT, TENANT, USER, isAgent);
    }

    @Test
    @DisplayName("bez tokenu -> 401")
    void noToken() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());

        verifyNoInteractions(contactService);
    }

    @Test
    @DisplayName("rola spoza listy -> 403")
    void otherRole() throws Exception {
        getAs("CUSTOMER", URL).andExpect(status().isForbidden());

        verifyNoInteractions(contactService);
    }

    @Test
    @DisplayName("odmowa dla agenta: zwykłe 409 invalid-operation, bez WARN w logu")
    void expectedRefusalIsNotAWarning() throws Exception {
        when(contactService.getTranscriptions(CONTACT, TENANT, USER, true))
                .thenThrow(new TranscriptAccessDeniedException("odmowa"));
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            getAs("AGENT", URL)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/invalid-operation"))
                    .andExpect(jsonPath("$.detail").value("odmowa"));
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).noneMatch(event -> event.getLevel().isGreaterOrEqual(Level.WARN));
    }

    @Test
    @DisplayName("mapowanie błędów: 409 cudzy kontakt, 404 brak kontaktu i nie-UUID")
    void errors() throws Exception {
        when(contactService.getTranscriptions(CONTACT, TENANT, USER, true))
                .thenThrow(new InvalidOperationException("cudzy"));
        getAs("AGENT", URL).andExpect(status().isConflict());

        when(contactService.getTranscriptions(CONTACT, TENANT, USER, false))
                .thenThrow(new EntityNotFoundException("brak"));
        getAs("SUPERVISOR", URL).andExpect(status().isNotFound());

        getAs("SUPERVISOR", "/api/contacts/mock-1/transcriptions").andExpect(status().isNotFound());
    }
}
