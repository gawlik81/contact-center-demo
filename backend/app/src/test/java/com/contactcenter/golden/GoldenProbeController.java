package com.contactcenter.golden;

import com.contactcenter.api.auth.dto.LoginRequest;
import com.contactcenter.api.campaign.dto.CampaignResponse;
import com.contactcenter.api.contact.dto.ContactResponse;
import com.contactcenter.api.contact.dto.CreateContactRequest;
import com.contactcenter.api.reports.dto.AgentReportRow;
import com.contactcenter.api.auth.dto.LoginResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Test-only controller that serves fixed DTO fixtures through the real MVC message-converter chain (the production
 * ObjectMapper) and echoes request bodies, so the golden tests see exactly what a real controller would write/read.
 * No real tokens or personal data: every value is an obviously fake fixture.
 */
@RestController
class GoldenProbeController {

    static final UUID TENANT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    static final UUID CONTACT = UUID.fromString("22222222-2222-4222-8222-222222222222");
    static final UUID AGENT = UUID.fromString("33333333-3333-4333-8333-333333333333");
    static final UUID QUEUE = UUID.fromString("44444444-4444-4444-8444-444444444444");
    static final UUID CAMPAIGN = UUID.fromString("55555555-5555-4555-8555-555555555555");

    @GetMapping("/probe/login-response")
    LoginResponse loginResponse() {
        return LoginResponse.of("fake-access-token", "fake-refresh-token", 900);
    }

    @GetMapping("/probe/login-response-mfa")
    LoginResponse loginResponseMfa() {
        return LoginResponse.mfaRequired("fake-mfa-token", "fake-refresh-token", 300);
    }

    @GetMapping("/probe/login-response-password-reset")
    LoginResponse loginResponsePasswordReset() {
        return LoginResponse.passwordResetRequired("fake-access-token", "fake-refresh-token", 900);
    }

    /** Completed phone contact: all timestamps set, some with fractional seconds; optional fields partly null. */
    @GetMapping("/probe/contact")
    ContactResponse contact() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("callSid", "CA-fake-0001");
        metadata.put("attempt", 2);
        metadata.put("ratio", 0.25);
        metadata.put("recorded", true);
        metadata.put("nullInsideMap", null);
        metadata.put("nested", Map.of("tags", List.of("vip", "retry")));
        return new ContactResponse(CONTACT, TENANT, null, AGENT, "Test Agent", QUEUE, null,
                "PHONE", "INBOUND", "COMPLETED", "+48500000000",
                Instant.parse("2026-11-04T10:15:30.123456Z"),
                Instant.parse("2026-11-04T10:15:31.100Z"),
                Instant.parse("2026-11-04T10:15:32Z"),
                Instant.parse("2026-11-04T10:20:32.999999999Z"),
                300, "RESOLVED", null, null, null, metadata,
                Instant.parse("2026-11-04T10:15:30.123456Z"),
                Instant.parse("2026-11-04T10:20:33.000001Z"),
                null);
    }

    /** Contact with only the mandatory pieces: every nullable field absent (non_null inclusion). */
    @GetMapping("/probe/contact-minimal")
    ContactResponse contactMinimal() {
        return new ContactResponse(CONTACT, TENANT, null, null, null, null, null,
                "EMAIL", "INBOUND", "QUEUED", null, null, null, null, null, null, null, null, null, null, null,
                Instant.parse("2026-11-04T10:15:30Z"), null, null);
    }

    @GetMapping("/probe/campaign")
    CampaignResponse campaign() {
        Map<String, Object> schedule = new LinkedHashMap<>();
        schedule.put("timezone", "Europe/Warsaw");
        schedule.put("days", List.of("MON", "TUE"));
        schedule.put("from", "09:00");
        schedule.put("to", "17:30");
        Map<String, Object> disposition = new LinkedHashMap<>();
        disposition.put("code", "RESOLVED");
        disposition.put("label", "Resolved");
        disposition.put("final", true);
        return new CampaignResponse(CAMPAIGN, TENANT, "Fixture campaign", "OUTBOUND", "PROGRESSIVE", schedule,
                "ACTIVE", QUEUE, List.of(disposition), 3, 30, 25, "+48221234567", AGENT,
                Instant.parse("2026-10-01T08:00:00.500Z"), Instant.parse("2026-11-04T10:15:30.123456Z"),
                false, 4, 100, 40, 60);
    }

    @GetMapping("/probe/agent-report")
    List<AgentReportRow> agentReport() {
        return List.of(
                new AgentReportRow(AGENT, "Test Agent", LocalDate.of(2026, 11, 4), 12, 187.5, 12.25, 0.8, "PHONE"),
                new AgentReportRow(AGENT, "Test Agent", LocalDate.of(2026, 11, 5), 0, 0, 0, 0, null));
    }

    @PostMapping("/probe/login")
    LoginRequest login(@Valid @RequestBody LoginRequest request) {
        return request;
    }

    @PostMapping("/probe/contact-request")
    CreateContactRequest contactRequest(@Valid @RequestBody CreateContactRequest request) {
        return request;
    }
}
